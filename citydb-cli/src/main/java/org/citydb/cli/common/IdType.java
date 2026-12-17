/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.common;

public enum IdType {
    OBJECT_ID("objectId"),
    DATABASE("database");

    private final String value;

    IdType(String value) {
        this.value = value;
    }

    public String toValue() {
        return value;
    }

    public static IdType fromValue(String value) {
        for (IdType v : IdType.values()) {
            if (v.value.equals(value)) {
                return v;
            }
        }

        return null;
    }

    @Override
    public String toString() {
        return value;
    }
}
