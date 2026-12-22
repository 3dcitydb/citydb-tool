/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.csv;

public class CsvException extends Exception {

    public CsvException() {
    }

    public CsvException(String message) {
        super(message);
    }

    public CsvException(Throwable cause) {
        super(cause);
    }

    public CsvException(String message, Throwable cause) {
        super(message, cause);
    }
}
