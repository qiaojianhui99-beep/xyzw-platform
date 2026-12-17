package com.xyzw.helper.support;

import org.postgresql.util.PSQLException;

/** 统一识别 PostgreSQL 约束名，避免各 Service 重复遍历异常链。 */
public final class ConstraintViolations {

    private ConstraintViolations() {
    }

    public static boolean isConstraint(Throwable exception, String constraintName) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException pg && pg.getServerErrorMessage() != null
                    && constraintName.equals(pg.getServerErrorMessage().getConstraint())) {
                return true;
            }
        }
        return false;
    }
}
