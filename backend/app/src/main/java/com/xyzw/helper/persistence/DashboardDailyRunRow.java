package com.xyzw.helper.persistence;

import lombok.Data;

/** MyBatis 每日 Run 趋势行。 */
@Data
public class DashboardDailyRunRow {
    private String day;
    private long total;
    private long succeeded;
    private long failed;
}
