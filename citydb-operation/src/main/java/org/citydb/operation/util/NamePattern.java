/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.util;

import org.citydb.database.schema.Namespace;
import org.citydb.database.schema.SchemaMapping;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;

import java.util.Optional;
import java.util.regex.Pattern;

public class NamePattern {
    private final String namespace;
    private final String localName;
    private final Pattern pattern;
    private final boolean hasWildcard;

    private NamePattern(String namespace, String localName) {
        this.namespace = namespace;
        this.localName = localName;
        pattern = toRegex(localName);
        hasWildcard = localName.contains("*");
    }

    public static NamePattern of(String name, SchemaMapping schemaMapping) throws RuleException {
        String value = name != null ? name.trim() : "";
        int index = value.indexOf(':');
        String prefix = index != -1 ? value.substring(0, index) : null;
        String localName = value.substring(index + 1);

        if (localName.isEmpty() || (prefix != null && prefix.isEmpty())) {
            throw new RuleException("Invalid name '" + name + "'.");
        }

        String namespace = null;
        if (prefix != null) {
            Namespace candidate = schemaMapping.getNamespaceByAlias(prefix);
            if (candidate == Namespace.UNDEFINED) {
                throw new RuleException("Unknown namespace prefix '" + prefix + "' in name '" + name + "'.");
            }

            namespace = candidate.getURI();
        }

        return new NamePattern(namespace, localName);
    }

    public Optional<String> getNamespace() {
        return Optional.ofNullable(namespace);
    }

    public String getLocalName() {
        return localName;
    }

    public boolean hasWildcard() {
        return hasWildcard;
    }

    public boolean isGeneric() {
        return Namespaces.GENERICS.equals(namespace);
    }

    public boolean matches(Name name) {
        return name != null && matches(name.getNamespace(), name.getLocalName());
    }

    public boolean matches(Name name, boolean predefined) {
        return name != null && matches(name.getNamespace(), name.getLocalName(), predefined);
    }

    public boolean matches(String namespace, String localName, boolean predefined) {
        return !(predefined && hasWildcard && isGeneric()) && matches(namespace, localName);
    }

    public boolean matches(String namespace, String localName) {
        return (this.namespace == null || this.namespace.equals(namespace))
                && localName != null
                && pattern.matcher(localName).matches();
    }

    private static Pattern toRegex(String localName) {
        String[] parts = localName.split("\\*", -1);
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                regex.append(".*");
            }

            if (!parts[i].isEmpty()) {
                regex.append(Pattern.quote(parts[i]));
            }
        }

        return Pattern.compile(regex.toString());
    }
}
