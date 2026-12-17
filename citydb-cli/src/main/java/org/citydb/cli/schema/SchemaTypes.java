/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.schema;

import org.citydb.database.schema.SchemaException;
import org.citydb.database.schema.Type;
import org.citydb.model.common.PrefixedName;
import org.citydb.util.schema.SchemaDescriber;

import java.util.LinkedHashSet;
import java.util.Set;

public class SchemaTypes {

    private SchemaTypes() {
    }

    public static Set<Type<?>> resolve(SchemaDescriber describer, String[] typeNames) throws SchemaException {
        Set<Type<?>> types = new LinkedHashSet<>();
        for (String typeName : typeNames) {
            types.add(describer.resolve(PrefixedName.of(typeName)));
        }

        return types;
    }
}
