package com.xyzw.helper.model.dto;

import java.util.List;

public record AuditLogPage(List<AuditLogView> records, long total, int page, int size) {
}
