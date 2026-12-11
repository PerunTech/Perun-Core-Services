package com.prtech.models;

import static com.prtech.models.DocumentAttachmentConfig.Action.DELETE;
import static com.prtech.models.DocumentAttachmentConfig.Action.READ;
import static com.prtech.models.DocumentAttachmentConfig.Action.REPLACE;
import static com.prtech.models.DocumentAttachmentConfig.Action.UPLOAD;
import static org.junit.Assert.assertEquals;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

import com.prtech.svarog_common.DbDataObject;

public class TestDocumentAttachmentConfig {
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

	@Test(expected = IllegalArgumentException.class)
	public void rejectsInvalidGroupIdsWhenConfiguringPermissions() {
		DocumentAttachmentConfig.setGroupIds(new DbDataObject(), DELETE, List.of(-1L));
	}
}
