/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.model.encoding;

import org.citydb.model.common.PrefixedName;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

public class PrefixedNameKeyWriter extends ValueSerializer<PrefixedName> {
    @Override
    public void serialize(PrefixedName name, JsonGenerator generator, SerializationContext context) {
        generator.writeName(name.getPrefix()
                .map(prefix -> prefix + ":" + name.getLocalName())
                .orElse(name.getLocalName()));
    }
}
