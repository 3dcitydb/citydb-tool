/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.schema;

import java.util.List;

public record GenericAttributeDescription(
        String name,
        List<String> types,
        List<GenericAttributeDescription> attributes) {
}
