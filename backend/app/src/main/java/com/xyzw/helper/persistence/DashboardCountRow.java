package com.xyzw.helper.persistence;

import lombok.Data;

/** MyBatis 聚合分组行：bucket + total。 */
@Data
public class DashboardCountRow {
    private String bucket;
    private long total;
}
