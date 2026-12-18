/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.exporter.util;

import org.citydb.database.schema.FeatureType;
import org.citydb.database.schema.SchemaMapping;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.common.PrefixedName;
import org.citydb.operation.exporter.options.PropertyOptions;
import org.citydb.operation.util.NamePattern;
import org.citydb.operation.util.RuleException;
import org.citydb.operation.util.TypeRules;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class PropertyProjection {
    private static final Name OBJECT_ID = Name.of("objectId", Namespaces.CORE);

    private final SchemaMapping schemaMapping;
    private final TypeRules<Rule> rules;
    private final Map<Name, Set<Name>> properties = new ConcurrentHashMap<>();
    private final Map<Name, Map<Name, Name>> renames = new ConcurrentHashMap<>();

    private record Rule(List<NamePattern> exclude, List<NamePattern> keep, Map<Name, Name> rename) {
    }

    private PropertyProjection(SchemaMapping schemaMapping, TypeRules<Rule> rules) {
        this.schemaMapping = schemaMapping;
        this.rules = rules;
    }

    public static PropertyProjection of(Map<PrefixedName, PropertyOptions> options, SchemaMapping schemaMapping) throws RuleException {
        return new PropertyProjection(schemaMapping, TypeRules.of(options, schemaMapping,
                (typeName, featureType, typeOptions) -> {
                    Parser parser = new Parser(typeName, featureType, schemaMapping);
                    PropertyOptions value = typeOptions != null ? typeOptions : new PropertyOptions();
                    return new Rule(parser.parseExclude(value.getExclude().orElse(null)),
                            parser.parse(value.getKeep().orElse(null)),
                            parser.parseRename(value.getRename().orElse(null)));
                }));
    }

    public boolean isEmpty() {
        return rules.isEmpty();
    }

    public boolean isExcluded(Name featureType, Name property) {
        if (property == null || OBJECT_ID.equals(property)) {
            return false;
        }

        List<NamePattern> exclude = rules.lookup(featureType, Rule::exclude);
        if (exclude == null || exclude.isEmpty()) {
            return false;
        }

        boolean predefined = getProperties(featureType).contains(property);
        return matches(exclude, property, predefined)
                && !matches(rules.lookup(featureType, Rule::keep), property, predefined);
    }

    public Map<Name, Name> getRename(Name featureType) {
        return renames.computeIfAbsent(featureType != null ? featureType : TypeRules.ROOT_TYPE, name -> {
            Map<Name, Name> rename = rules.lookup(name, Rule::rename);
            if (rename == null || rename.isEmpty()) {
                return Collections.emptyMap();
            }

            Set<Name> predefined = getProperties(name);
            Map<Name, Name> result = new LinkedHashMap<>(rename);
            result.keySet().removeIf(predefined::contains);
            return Collections.unmodifiableMap(result);
        });
    }

    private boolean matches(List<NamePattern> patterns, Name property, boolean predefined) {
        if (patterns != null) {
            for (NamePattern pattern : patterns) {
                if (pattern.matches(property, predefined)) {
                    return true;
                }
            }
        }

        return false;
    }

    private Set<Name> getProperties(Name featureType) {
        return properties.computeIfAbsent(featureType != null ? featureType : TypeRules.ROOT_TYPE, name -> {
            FeatureType type = schemaMapping.getFeatureType(name);
            if (type == FeatureType.UNDEFINED) {
                type = schemaMapping.getFeatureType(TypeRules.ROOT_TYPE);
            }

            return Set.copyOf(type.getProperties().keySet());
        });
    }

    private static class Parser {
        private final PrefixedName typeName;
        private final SchemaMapping schemaMapping;
        private final Set<Name> properties;

        Parser(PrefixedName typeName, FeatureType featureType, SchemaMapping schemaMapping) {
            this.typeName = typeName;
            this.schemaMapping = schemaMapping;

            properties = new HashSet<>(featureType.getProperties().keySet());
            for (FeatureType candidate : schemaMapping.getFeatureTypes()) {
                if (candidate.isSubTypeOf(featureType)) {
                    properties.addAll(candidate.getDeclaredProperties().keySet());
                }
            }
        }

        List<NamePattern> parseExclude(List<String> names) throws RuleException {
            List<NamePattern> patterns = parse(names);
            if (patterns != null) {
                for (NamePattern pattern : patterns) {
                    if (!pattern.hasWildcard() && pattern.matches(OBJECT_ID)) {
                        throw new RuleException("The property 'core:objectId' of the feature type '" + typeName +
                                "' cannot be excluded.");
                    }
                }
            }

            return patterns;
        }

        List<NamePattern> parse(List<String> names) throws RuleException {
            if (names == null) {
                return null;
            }

            List<NamePattern> patterns = new ArrayList<>(names.size());
            for (String name : names) {
                patterns.add(parseProperty(name));
            }

            return patterns;
        }

        Map<Name, Name> parseRename(Map<String, String> names) throws RuleException {
            if (names == null) {
                return null;
            }

            Map<Name, Name> rename = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : names.entrySet()) {
                rename.put(parseGenericName(entry.getKey()), parseGenericName(entry.getValue()));
            }

            return rename;
        }

        private NamePattern parseProperty(String name) throws RuleException {
            NamePattern pattern = NamePattern.of(name, schemaMapping);
            if (!pattern.hasWildcard()
                    && !pattern.isGeneric()
                    && properties.stream().noneMatch(pattern::matches)) {
                throw new RuleException("The property '" + name.trim() + "' is not defined for the feature type '" +
                        typeName + "' or its subtypes.");
            }

            return pattern;
        }

        private Name parseGenericName(String name) throws RuleException {
            NamePattern pattern = NamePattern.of(name, schemaMapping);
            if (!pattern.isGeneric() || pattern.hasWildcard()) {
                throw new RuleException("The name '" + name.trim() + "' of the feature type '" + typeName +
                        "' must be the name of a generic attribute without wildcard.");
            }

            return Name.of(pattern.getLocalName(), Namespaces.GENERICS);
        }
    }
}
