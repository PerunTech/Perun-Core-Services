package com.prtech.models;

import static com.prtech.svarog_common.DbDataField.DbFieldType.BOOLEAN;
import static com.prtech.svarog_common.DbDataField.DbFieldType.NUMERIC;
import static com.prtech.svarog_common.DbDataField.DbFieldType.NVARCHAR;
import static com.prtech.svarog_common.DbDataField.DbFieldType.TEXT;
import static com.prtech.svarog_common.DbSearchCriterion.DbCompareOperand.EQUAL;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.prtech.svarog.Sv;
import com.prtech.svarog.SvException;
import com.prtech.svarog.SvReader;
import com.prtech.svarog.svCONST;
import com.prtech.svarog_common.DbDataArray;
import com.prtech.svarog_common.DbDataField;
import com.prtech.svarog_common.DbDataField.DbFieldType;
import com.prtech.svarog_common.DbDataObject;
import com.prtech.svarog_common.DbDataTable;
import com.prtech.svarog_common.DbSearchCriterion;
import com.prtech.svarog_common.DbSearchExpression;

public final class DocumentAttachmentConfig {
	public static final String CONFIG_TABLE = "DOC_ATTACHMENT_CONFIG";
	public static final String PRINT_TEMPLATE_PATH = "PRINT_TEMPLATE_PATH";

	private static final String CONTEXT_CODE = "CONTEXT_CODE";
	private static final String PARENT_TYPE_ID = "PARENT_TYPE_ID";
	private static final String DOCUMENT_TYPE = "DOCUMENT_TYPE";

	public enum Action {
		READ, UPLOAD, REPLACE, DELETE;

		private String groupField() {
			return name() + "_GROUP_IDS";
		}
	}

	private DocumentAttachmentConfig() {
	}

	public static DbDataTable createConfigTable() {
		String uniqueKey = "uq_doc_attachment_config";
		DbDataField printTemplatePath = field(PRINT_TEMPLATE_PATH, NVARCHAR, 500);
		printTemplatePath.setIsNull(true);
		return table(
				uniqueField(CONTEXT_CODE, NVARCHAR, 80, uniqueKey),
				uniqueField(PARENT_TYPE_ID, NUMERIC, 18, uniqueKey),
				uniqueField(DOCUMENT_TYPE, NVARCHAR, 80, uniqueKey),
				field("DOCUMENT_LABEL", NVARCHAR, 200),
				printTemplatePath,
				field("SORT_ORDER", NUMERIC, 9),
				field("REQUIRED", BOOLEAN, 0),
				field("MAX_FILES", NUMERIC, 9),
				groupField(Action.READ), groupField(Action.UPLOAD), groupField(Action.REPLACE), groupField(Action.DELETE));
	}

	public static List<DbDataObject> getConfigurations(SvReader reader, String contextCode, Long parentTypeId)
			throws SvException {
		Long configType = SvReader.getTypeIdByName(CONFIG_TABLE);
		if (contextCode == null || contextCode.isBlank() || parentTypeId == null || configType == null) {
			return List.of();
		}
		DbSearchExpression filter = new DbSearchExpression()
				.addDbSearchItem(new DbSearchCriterion(CONTEXT_CODE, EQUAL, contextCode))
				.addDbSearchItem(new DbSearchCriterion(PARENT_TYPE_ID, EQUAL, parentTypeId))
				.addDbSearchItem(new DbSearchCriterion("STATUS", EQUAL, svCONST.STATUS_VALID));
		return reader.getObjects(filter, configType, null, 0, 0).getItems().stream()
				.sorted(Comparator.comparingLong(item -> item.getAsLong("SORT_ORDER"))).collect(Collectors.toList());
	}

	static EnumSet<Action> getAllowedActions(SvReader reader, String contextCode, Long parentTypeId,
			Long parentId, String documentType) throws SvException {
		if (contextCode == null || contextCode.isBlank() || documentType == null || documentType.isBlank()
				|| parentTypeId == null || parentId == null || parentId <= 0) {
			return EnumSet.noneOf(Action.class);
		}
		DbSearchCriterion parentSearch = new DbSearchCriterion("OBJECT_ID", EQUAL, parentId);
		if (reader.getObjects(parentSearch, parentTypeId, null, 1, 0).getItems().isEmpty()) {
			return EnumSet.noneOf(Action.class);
		}
		DbSearchExpression configSearch = new DbSearchExpression()
				.addDbSearchItem(new DbSearchCriterion(CONTEXT_CODE, EQUAL, contextCode))
				.addDbSearchItem(new DbSearchCriterion(PARENT_TYPE_ID, EQUAL, parentTypeId))
				.addDbSearchItem(new DbSearchCriterion(DOCUMENT_TYPE, EQUAL, documentType))
				.addDbSearchItem(new DbSearchCriterion("STATUS", EQUAL, svCONST.STATUS_VALID));
		Long configType = SvReader.getTypeIdByName(CONFIG_TABLE);
		if (configType == null) {
			return EnumSet.noneOf(Action.class);
		}
		DbDataArray configurations = reader.getObjects(configSearch, configType,
				null, 2, 0);
		if (configurations.getItems().size() != 1) {
			return EnumSet.noneOf(Action.class);
		}

		Set<Long> groupIds = new HashSet<>();
		for (DbDataObject group : reader.getUserGroups().getItems()) {
			groupIds.add(group.getObjectId());
		}
		if (groupIds.isEmpty()) {
			return EnumSet.noneOf(Action.class);
		}

		return collectAllowedActions(configurations.getItems().get(0), groupIds);
	}

	static EnumSet<Action> collectAllowedActions(DbDataObject config, Set<Long> groupIds) {
		EnumSet<Action> allowed = EnumSet.noneOf(Action.class);
		for (Action action : Action.values()) {
			if (!Collections.disjoint(groupIds, getGroupIds(config, action))) {
				allowed.add(action);
			}
		}
		return allowed;
	}

	public static Set<Long> getGroupIds(DbDataObject config, Action action) {
		String storedGroups = config.getAsString(action.groupField());
		if (storedGroups == null || storedGroups.isBlank()) {
			return Set.of();
		}
		try {
			JsonElement groups = JsonParser.parseString(storedGroups);
			if (!groups.isJsonArray()) {
				return Set.of();
			}
			Set<Long> groupIds = new HashSet<>();
			for (JsonElement group : groups.getAsJsonArray()) {
				if (!group.isJsonPrimitive()) {
					return Set.of();
				}
				long groupId = Long.parseLong(group.getAsString());
				if (!isUserGroupId(groupId)) {
					return Set.of();
				}
				groupIds.add(groupId);
			}
			return groupIds;
		} catch (JsonParseException | NumberFormatException e) {
			return Set.of();
		}
	}

	/**
	 * Updates one group selection on the configuration object. The caller saves the
	 * configuration after applying all selections.
	 */
	public static void setGroupIds(DbDataObject config, Action action, Collection<Long> groupIds) {
		TreeSet<Long> sortedGroups = new TreeSet<>();
		for (Long groupId : groupIds) {
			if (groupId == null || !isUserGroupId(groupId)) {
				throw new IllegalArgumentException("Expected a Svarog user group ID");
			}
			sortedGroups.add(groupId);
		}
		JsonArray groups = new JsonArray();
		for (Long groupId : sortedGroups) {
			groups.add(groupId.toString());
		}
		config.setVal(action.groupField(), groups.toString());
	}

	private static boolean isUserGroupId(long groupId) {
		return groupId > 0 || groupId == svCONST.SID_ADMINISTRATORS || groupId == svCONST.SID_USERS;
	}

	private static DbDataField groupField(Action action) {
		DbDataField field = field(action.groupField(), TEXT, 0);
		field.setIsNull(true);
		return field;
	}

	private static DbDataTable table(DbDataField... fields) {
		String label = "document_attachment_config";
		DbDataTable table = new DbDataTable();
		table.setDbTableName(CONFIG_TABLE);
		table.setDbRepoName("{MASTER_REPO}");
		table.setDbSchema("{DEFAULT_SCHEMA}");
		table.setIsSystemTable(false);
		table.setIsRepoTable(false);
		table.setLabel_code(label);
		table.setUse_cache(false);

		DbDataField[] tableFields = new DbDataField[fields.length + 1];
		DbDataField primaryKey = field("PKID", NUMERIC, 18);
		primaryKey.setIsPrimaryKey(true);
		tableFields[0] = primaryKey;
		System.arraycopy(fields, 0, tableFields, 1, fields.length);
		for (DbDataField field : tableFields) {
			field.setLabel_code(label + "." + field.getDbFieldName().toLowerCase(Locale.ROOT));
		}
		table.setDbTableFields(tableFields);
		return table;
	}

	private static DbDataField field(String name, DbFieldType type, int size) {
		DbDataField field = new DbDataField();
		field.setDbFieldName(name);
		field.setDbFieldType(type);
		field.setIsNull(false);
		if (size > 0) {
			field.setDbFieldSize(size);
		}
		if (type == NUMERIC) {
			field.setDbFieldScale(0);
		}
		return field;
	}

	private static DbDataField uniqueField(String name, DbFieldType type, int size, String constraint) {
		DbDataField field = field(name, type, size);
		field.setIsUnique(true);
		field.setUnique_constraint_name(constraint);
		field.setUnique_level(Sv.TABLE);
		return field;
	}
}
