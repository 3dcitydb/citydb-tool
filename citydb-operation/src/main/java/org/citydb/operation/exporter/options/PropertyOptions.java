/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.exporter.options;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public class PropertyOptions {
    private List<String> exclude;
    private List<String> keep;
    private Map<String, String> rename;

    public Optional<List<String>> getExclude() {
        return Optional.ofNullable(exclude);
    }

    public PropertyOptions setExclude(List<String> exclude) {
        this.exclude = exclude;
        return this;
    }

    public Optional<List<String>> getKeep() {
        return Optional.ofNullable(keep);
    }

    public PropertyOptions setKeep(List<String> keep) {
        this.keep = keep;
        return this;
    }

    public Optional<Map<String, String>> getRename() {
        return Optional.ofNullable(rename);
    }

    public PropertyOptions setRename(Map<String, String> rename) {
        this.rename = rename;
        return this;
    }
}
