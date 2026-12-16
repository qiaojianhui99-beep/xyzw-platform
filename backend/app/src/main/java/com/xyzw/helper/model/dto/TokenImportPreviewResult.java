package com.xyzw.helper.model.dto;

import java.util.List;

public record TokenImportPreviewResult(int total, List<PreviewItem> items) {

    public record PreviewItem(int index, String platform, String accountName,
                              String maskedHint, boolean duplicate) {
    }
}
