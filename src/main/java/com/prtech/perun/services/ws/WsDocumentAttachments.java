package com.prtech.perun.services.ws;

import java.io.IOException;
import java.io.InputStream;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.locks.ReentrantLock;

import javax.ws.rs.Consumes;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.StreamingOutput;

import org.glassfish.jersey.media.multipart.FormDataContentDisposition;
import org.glassfish.jersey.media.multipart.FormDataParam;
import org.joda.time.DateTime;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.prtech.models.BaseObjectModel;
import com.prtech.models.DocumentAttachmentConfig;
import com.prtech.models.DocumentAttachmentConfig.Action;
import com.prtech.models.ModelFactoryRegistry;
import com.prtech.perun.PerunUtil;
import com.prtech.svarog.I18n;
import com.prtech.svarog.SvException;
import com.prtech.svarog.SvFileStore;
import com.prtech.svarog.SvLock;
import com.prtech.svarog.SvReader;
import com.prtech.svarog.svCONST;
import com.prtech.svarog_common.DbDataObject;

/** Configured documents stored on the owning business record. */
@Path("/WsDocumentAttachments")
@Produces(MediaType.APPLICATION_JSON)
public class WsDocumentAttachments {
	private static final String OWNER = "/{sessionId}/{context}/{table}/{objectId}";
	private static final String ATTACHMENT = "ATTACHMENT";
	private static final int MAX_UPLOAD_BYTES = 25 * 1024 * 1024;

	@GET
	@Path(OWNER)
	public Response list(@PathParam("sessionId") String sessionId, @PathParam("context") String context,
			@PathParam("table") String table, @PathParam("objectId") Long id) {
		try (SvReader reader = new SvReader(sessionId); SvFileStore files = new SvFileStore(reader)) {
			DbDataObject parent = parent(reader, table, id);
			BaseObjectModel model = ModelFactoryRegistry.createModel(table);
			if (parent == null || model == null) {
				return Response.status(Response.Status.NOT_FOUND).build();
			}
			List<DbDataObject> attached = files.getFiles(parent, ATTACHMENT, null).getItems();
			String locale = reader.getUserLocaleId(reader.getInstanceUser());
			JsonArray result = new JsonArray();
			for (DbDataObject row : DocumentAttachmentConfig.getConfigurations(reader, context, parent.getObjectType())) {
				String code = row.getAsString("DOCUMENT_TYPE");
				EnumSet<Action> actions = model.getDocumentAttachmentActions(reader, id, context, code);
				if (!actions.contains(Action.READ)) {
					continue;
				}
				JsonObject document = new JsonObject();
				document.addProperty("code", code);
				document.addProperty("label", I18n.getText(locale, row.getAsString("DOCUMENT_LABEL")));
				String printTemplate = row.getAsString(DocumentAttachmentConfig.PRINT_TEMPLATE_PATH);
				if (printTemplate != null && !printTemplate.isBlank()) {
					document.addProperty("printTemplatePath", printTemplate);
				}
				document.addProperty("required", Boolean.TRUE.equals(row.getVal("REQUIRED")));
				document.addProperty("upload", actions.contains(Action.UPLOAD));
				document.addProperty("replace", actions.contains(Action.REPLACE));
				JsonArray existing = new JsonArray();
				matching(attached, code).forEach(file -> {
					JsonObject item = new JsonObject();
					item.addProperty("id", file.getObjectId().toString());
					item.addProperty("name", file.getAsString("FILE_NAME"));
					existing.add(item);
				});
				document.add("files", existing);
				result.add(document);
			}
			return Response.ok(result.toString()).header("Cache-Control", "no-store").build();
		} catch (SvException e) {
			return PerunUtil.handleException(e, "Could not load configured attachments");
		}
	}

	@GET
	@Path(OWNER + "/{document}/{fileId}")
	@Produces(MediaType.APPLICATION_OCTET_STREAM)
	public Response download(@PathParam("sessionId") String sessionId, @PathParam("context") String context,
			@PathParam("table") String table, @PathParam("objectId") Long id,
			@PathParam("document") String code, @PathParam("fileId") Long fileId) {
		try (SvReader reader = new SvReader(sessionId); SvFileStore files = new SvFileStore(reader)) {
			DbDataObject parent = parent(reader, table, id);
			if (parent == null || !allowed(reader, table, id, context, code, Action.READ)) {
				return Response.status(Response.Status.NOT_FOUND).build();
			}
			DbDataObject file = matching(files.getFiles(parent, ATTACHMENT, null).getItems(), code).stream()
					.filter(item -> fileId.equals(item.getObjectId())).findFirst().orElse(null);
			if (file == null) {
				return Response.status(Response.Status.NOT_FOUND).build();
			}
			StreamingOutput body = output -> {
				try (SvReader downloadReader = new SvReader(sessionId);
						SvFileStore store = new SvFileStore(downloadReader);
						InputStream input = store.getFileAsStream(file)) {
					input.transferTo(output);
				} catch (SvException e) {
					throw new IOException("Could not read attachment", e);
				}
			};
			return Response.ok(body).header("Content-Disposition",
					"attachment; filename=\"" + safeName(file.getAsString("FILE_NAME")).replaceAll("[^ -~]", "_") + "\"")
					.header("Cache-Control", "no-store").build();
		} catch (SvException e) {
			return PerunUtil.handleException(e, "Could not download configured attachment");
		}
	}

	@POST
	@Path(OWNER + "/{document}")
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	public Response upload(@PathParam("sessionId") String sessionId, @PathParam("context") String context,
			@PathParam("table") String table, @PathParam("objectId") Long id, @PathParam("document") String code,
			@FormDataParam("file") InputStream input, @FormDataParam("file") FormDataContentDisposition details,
			@FormDataParam("replaceId") Long replaceId) {
		if (input == null || details == null || details.getFileName() == null) {
			return Response.status(Response.Status.BAD_REQUEST).build();
		}
		String lockKey = lockKey(table, id);
		ReentrantLock lock = SvLock.getLock(lockKey, false, 0);
		if (lock == null) {
			return Response.status(Response.Status.CONFLICT).build();
		}
		try (SvReader reader = new SvReader(sessionId); SvFileStore files = new SvFileStore(reader)) {
			DbDataObject parent = parent(reader, table, id);
			Action action = replaceId == null ? Action.UPLOAD : Action.REPLACE;
			if (parent == null || !allowed(reader, table, id, context, code, action)) {
				return Response.status(Response.Status.FORBIDDEN).build();
			}
			List<DbDataObject> existing = matching(files.getFiles(parent, ATTACHMENT, null).getItems(), code);
			DbDataObject config = DocumentAttachmentConfig.getConfigurations(reader, context, parent.getObjectType()).stream()
					.filter(row -> code.equals(row.getAsString("DOCUMENT_TYPE"))).findFirst().orElse(null);
			if (config == null) {
				return Response.status(Response.Status.FORBIDDEN).build();
			}
			if (replaceId == null && existing.size() >= config.getAsLong("MAX_FILES")) {
				return Response.status(Response.Status.CONFLICT).build();
			}
			DbDataObject file = replaceId == null ? new DbDataObject(svCONST.OBJECT_TYPE_FILE)
					: existing.stream().filter(item -> replaceId.equals(item.getObjectId())).findFirst().orElse(null);
			if (file == null) {
				return Response.status(Response.Status.NOT_FOUND).build();
			}
			String name = safeName(details.getFileName());
			byte[] bytes = input.readNBytes(MAX_UPLOAD_BYTES + 1);
			if (bytes.length == 0) {
				return Response.status(Response.Status.BAD_REQUEST).build();
			}
			if (bytes.length > MAX_UPLOAD_BYTES) {
				return Response.status(413).build();
			}
			file.setVal("FILE_TYPE", ATTACHMENT);
			file.setVal("FILE_NAME", name);
			file.setVal("FILE_NOTES", code + "_FILE");
			file.setVal("FILE_SIZE", bytes.length);
			file.setVal("FILE_DATE", DateTime.now());
			file.setVal("FILE_STORE_ID", 0L);
			files.saveFile(file, replaceId == null ? parent : null, bytes, true);
			return Response.noContent().build();
		} catch (IOException | SvException e) {
			return PerunUtil.handleException(e, "Could not save configured attachment");
		} finally {
			SvLock.releaseLock(lockKey, lock);
		}
	}

	/** Use the same lock when changing the owning record's editing state. */
	public static String lockKey(String table, Long id) {
		return "document-attachment:" + table.toUpperCase(Locale.ROOT) + ":" + id;
	}

	private static DbDataObject parent(SvReader reader, String table, Long id) throws SvException {
		Long type = SvReader.getTypeIdByName(table);
		return type == null || id == null || id <= 0 ? null : reader.getObjectById(id, type, null);
	}

	private static boolean allowed(SvReader reader, String table, Long id, String context, String code, Action action)
			throws SvException {
		BaseObjectModel model = ModelFactoryRegistry.createModel(table);
		return model != null && model.getDocumentAttachmentActions(reader, id, context, code).contains(action);
	}

	private static List<DbDataObject> matching(List<DbDataObject> attached, String code) {
		return attached.stream().filter(file -> {
			String notes = file.getAsString("FILE_NOTES");
			return code.equals(notes) || (code + "_FILE").equals(notes);
		}).sorted(Comparator.comparing(DbDataObject::getObjectId).reversed())
				.collect(java.util.stream.Collectors.toList());
	}

	private static String safeName(String name) {
		if (name == null) {
			return "attachment";
		}
		String cleaned = name.replaceAll("[\\p{Cntrl}\"\\\\/]", "_").trim();
		return cleaned.isEmpty() ? "attachment" : cleaned.substring(0, Math.min(240, cleaned.length()));
	}
}
