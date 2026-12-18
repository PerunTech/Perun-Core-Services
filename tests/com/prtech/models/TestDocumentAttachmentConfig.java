package com.prtech.models;

import static com.prtech.models.DocumentAttachmentConfig.Action.DELETE;
import static com.prtech.models.DocumentAttachmentConfig.Action.READ;
import static com.prtech.models.DocumentAttachmentConfig.Action.REPLACE;
import static com.prtech.models.DocumentAttachmentConfig.Action.UPLOAD;
import static com.prtech.svarog_common.DbDataField.DbFieldType.NUMERIC;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

import com.prtech.perun.services.ws.DbInit;
import com.prtech.svarog.svCONST;
import com.prtech.svarog_common.DbDataField;
import com.prtech.svarog_common.DbDataObject;
import com.prtech.svarog_common.DbDataTable;

public class TestDocumentAttachmentConfig {
	@Test
	public void registersATableThatFitsSvarogMetadata() {
		DbDataTable table = new DbInit().getCustomObjectTypes().stream()
				.filter(item -> DocumentAttachmentConfig.CONFIG_TABLE.equals(item.getDbTableName()))
				.findFirst().orElseThrow();
		assertTrue("SVAROG TABLE_NAME allows 25 characters", table.getDbTableName().length() <= 25);
		assertEquals("document_attachment_config", table.getLabel_code());

		DbDataField pkid = table.getDbTableFields()[0];
		assertEquals("PKID", pkid.getDbFieldName());
		assertEquals(NUMERIC, pkid.getDbFieldType());
		assertEquals(Integer.valueOf(18), pkid.getDbFieldSize());
		assertEquals(Integer.valueOf(0), pkid.getDbFieldScale());
		assertEquals(Boolean.FALSE, pkid.getIsNull());
		assertEquals(Boolean.TRUE, pkid.getIsPrimaryKey());
		DbDataField printPath = Arrays.stream(table.getDbTableFields())
				.filter(field -> DocumentAttachmentConfig.PRINT_TEMPLATE_PATH.equals(field.getDbFieldName()))
				.findFirst().orElseThrow();
		assertEquals(Boolean.TRUE, printPath.getIsNull());
		assertEquals("document_attachment_config.print_template_path", printPath.getLabel_code());
	}
	@Test
	public void combinesGrantsForTheSameDocumentAcrossUserGroups() {
		DbDataObject config = new DbDataObject();
		DocumentAttachmentConfig.setGroupIds(config, READ, List.of(1L, 3L, 1L));
		DocumentAttachmentConfig.setGroupIds(config, UPLOAD, List.of(2L, 3L));
		DocumentAttachmentConfig.setGroupIds(config, REPLACE, List.of(2L, 3L));
		DocumentAttachmentConfig.setGroupIds(config, DELETE, List.of(3L));

		assertEquals(Set.of(1L, 3L), DocumentAttachmentConfig.getGroupIds(config, READ));
		assertEquals(EnumSet.of(READ), DocumentAttachmentConfig.collectAllowedActions(config, Set.of(1L)));
		assertEquals(EnumSet.of(READ, UPLOAD, REPLACE),
				DocumentAttachmentConfig.collectAllowedActions(config, Set.of(1L, 2L)));
		assertEquals(EnumSet.allOf(DocumentAttachmentConfig.Action.class),
				DocumentAttachmentConfig.collectAllowedActions(config, Set.of(1L, 2L, 3L)));
		assertEquals(EnumSet.noneOf(DocumentAttachmentConfig.Action.class),
				DocumentAttachmentConfig.collectAllowedActions(config, Set.of(4L)));
	}

	@Test
	public void emptyAndInvalidGroupSelectionsGrantNoActions() {
		DbDataObject config = new DbDataObject();
		DocumentAttachmentConfig.setGroupIds(config, READ, List.of(1L));
		DocumentAttachmentConfig.setGroupIds(config, UPLOAD, List.of());
		config.setVal("DELETE_GROUP_IDS", "[\"1\", \"invalid\"]");

		assertEquals(EnumSet.of(READ), DocumentAttachmentConfig.collectAllowedActions(config, Set.of(1L)));
		assertEquals(Set.of(), DocumentAttachmentConfig.getGroupIds(config, DELETE));
	}

	@Test
	public void acceptsBuiltInSvarogGroupsAlongsideCustomGroups() {
		DbDataObject config = new DbDataObject();
		DocumentAttachmentConfig.setGroupIds(config, READ, List.of(svCONST.SID_ADMINISTRATORS, svCONST.SID_USERS, 42L));
		DocumentAttachmentConfig.setGroupIds(config, UPLOAD, List.of(svCONST.SID_ADMINISTRATORS));

		assertEquals(Set.of(svCONST.SID_ADMINISTRATORS, svCONST.SID_USERS, 42L),
				DocumentAttachmentConfig.getGroupIds(config, READ));
		assertEquals(EnumSet.of(READ, UPLOAD),
				DocumentAttachmentConfig.collectAllowedActions(config, Set.of(svCONST.SID_ADMINISTRATORS)));
		assertEquals(EnumSet.of(READ),
				DocumentAttachmentConfig.collectAllowedActions(config, Set.of(svCONST.SID_USERS)));
	}

	@Test(expected = IllegalArgumentException.class)
	public void rejectsInvalidGroupIdsWhenConfiguringPermissions() {
		DocumentAttachmentConfig.setGroupIds(new DbDataObject(), DELETE, List.of(svCONST.SID_NOBODY));
	}
}
