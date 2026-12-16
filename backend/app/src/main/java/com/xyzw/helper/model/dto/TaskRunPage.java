package com.xyzw.helper.model.dto;

import java.util.List;

public record TaskRunPage(List<TaskRunView> records, long total, int page, int size) {
}
