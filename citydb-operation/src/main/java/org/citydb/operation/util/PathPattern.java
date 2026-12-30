/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.util;

import org.citydb.database.schema.SchemaMapping;
import org.citydb.model.common.Name;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public class PathPattern {
    private static final Pattern STEP_SEPARATOR = Pattern.compile("(?<!\\\\)\\.");

    private final List<NamePattern> steps;

    private PathPattern(List<NamePattern> steps) {
        this.steps = steps;
    }

    public static PathPattern of(String path, SchemaMapping schemaMapping) throws RuleException {
        String[] names = STEP_SEPARATOR.split(path != null ? path : "", -1);
        List<NamePattern> steps = new ArrayList<>(names.length);
        for (String name : names) {
            if (names.length > 1 && name.isBlank()) {
                throw new RuleException("Invalid path '" + path + "'.");
            }

            steps.add(NamePattern.of(name.replace("\\.", "."), schemaMapping));
        }

        return new PathPattern(steps);
    }

    public List<NamePattern> getSteps() {
        return steps;
    }

    public int size() {
        return steps.size();
    }

    public boolean hasWildcard() {
        return steps.stream().anyMatch(NamePattern::hasWildcard);
    }

    public boolean includes(List<Name> path, boolean predefined) {
        return steps.size() <= path.size() && matches(path, steps.size(), predefined);
    }

    public boolean leadsBelow(List<Name> path, boolean predefined) {
        return steps.size() > path.size() && matches(path, path.size(), predefined);
    }

    private boolean matches(List<Name> path, int size, boolean predefined) {
        for (int i = 0; i < size; i++) {
            if (!steps.get(i).matches(path.get(i), predefined && i == 0)) {
                return false;
            }
        }

        return true;
    }
}
