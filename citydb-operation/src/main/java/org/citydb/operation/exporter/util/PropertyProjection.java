/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.exporter.util;

import org.citydb.database.schema.DataType;
import org.citydb.database.schema.FeatureType;
import org.citydb.database.schema.Property;
import org.citydb.database.schema.SchemaMapping;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.common.PrefixedName;
import org.citydb.operation.exporter.options.PropertyOptions;
import org.citydb.operation.util.NamePattern;
import org.citydb.operation.util.PathPattern;
import org.citydb.operation.util.RuleException;
import org.citydb.operation.util.TypeRules;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

public class PropertyProjection {
    private static final Name OBJECT_ID = Name.of("objectId", Namespaces.CORE);
    private static final Name ADDRESS = Name.of("Address", Namespaces.CORE);

    private final SchemaMapping schemaMapping;
    private final TypeRules<Rule> rules;
    private final Map<Name, Set<Name>> properties = new ConcurrentHashMap<>();
    private final Map<Name, Map<Name, Name>> renames = new ConcurrentHashMap<>();

    public enum Decision {
        KEEP,
        KEEP_MEMBERS,
        EXCLUDE_MEMBERS,
        EXCLUDE
    }

    private record Rule(List<PathPattern> exclude, List<PathPattern> keep, Map<Name, Name> rename) {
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
        return property != null && getDecision(featureType, List.of(property)) == Decision.EXCLUDE;
    }

    public Decision getDecision(Name featureType, List<Name> path) {
        List<PathPattern> exclude = rules.lookup(featureType, Rule::exclude);
        if (exclude == null || exclude.isEmpty() || OBJECT_ID.equals(path.getFirst())) {
            return Decision.KEEP;
        }

        List<PathPattern> keep = rules.lookup(featureType, Rule::keep);
        if (keep == null) {
            keep = List.of();
        }

        // the longer path wins, so that members can be excluded from a kept property and vice versa
        boolean predefined = getProperties(featureType).contains(path.getFirst());
        if (getMatchingSteps(exclude, path, predefined) > getMatchingSteps(keep, path, predefined)) {
            return leadsBelow(keep, path, predefined) ? Decision.KEEP_MEMBERS : Decision.EXCLUDE;
        } else {
            return leadsBelow(exclude, path, predefined) ? Decision.EXCLUDE_MEMBERS : Decision.KEEP;
        }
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

    private int getMatchingSteps(List<PathPattern> patterns, List<Name> path, boolean predefined) {
        return patterns.stream()
                .filter(pattern -> pattern.includes(path, predefined))
                .mapToInt(PathPattern::size)
                .max().orElse(0);
    }

    private boolean leadsBelow(List<PathPattern> patterns, List<Name> path, boolean predefined) {
        return patterns.stream().anyMatch(pattern -> pattern.leadsBelow(path, predefined));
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
        private final List<Property> properties;

        Parser(PrefixedName typeName, FeatureType featureType, SchemaMapping schemaMapping) {
            this.typeName = typeName;
            this.schemaMapping = schemaMapping;

            properties = new ArrayList<>(featureType.getProperties().values());
            for (FeatureType candidate : schemaMapping.getFeatureTypes()) {
                if (candidate.isSubTypeOf(featureType)) {
                    properties.addAll(candidate.getDeclaredProperties().values());
                }
            }
        }

        List<PathPattern> parseExclude(List<String> names) throws RuleException {
            List<PathPattern> patterns = parse(names);
            if (patterns != null) {
                for (PathPattern pattern : patterns) {
                    if (!pattern.hasWildcard() && pattern.includes(List.of(OBJECT_ID), true)) {
                        throw new RuleException("The property 'core:objectId' of the feature type '" + typeName +
                                "' cannot be excluded.");
                    }
                }
            }

            return patterns;
        }

        List<PathPattern> parse(List<String> names) throws RuleException {
            if (names == null) {
                return null;
            }

            List<PathPattern> patterns = new ArrayList<>(names.size());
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

        private PathPattern parseProperty(String name) throws RuleException {
            PathPattern pattern = PathPattern.of(name, schemaMapping);
            if (pattern.hasWildcard()) {
                if (pattern.size() > 1) {
                    throw new RuleException("The path '" + name.trim() + "' of the feature type '" + typeName +
                            "' must not have wildcards.");
                }
            } else if (!pattern.getSteps().getFirst().isGeneric()) {
                checkPath(name, pattern);
            }

            return pattern;
        }

        private void checkPath(String name, PathPattern pattern) throws RuleException {
            List<Property> candidates = properties;
            for (int i = 0; i < pattern.size(); i++) {
                if (i > 0) {
                    if (candidates.stream().noneMatch(this::allowsMembers)) {
                        throw new RuleException("The path '" + name.trim() + "' of the feature type '" + typeName +
                                "' must not lead into a feature or a geometry.");
                    }

                    candidates = candidates.stream()
                            .filter(this::allowsMembers)
                            .flatMap(this::getMembers)
                            .toList();
                }

                NamePattern step = pattern.getSteps().get(i);
                candidates = candidates.stream()
                        .filter(property -> step.matches(property.getName()))
                        .toList();
                if (candidates.isEmpty()) {
                    throw new RuleException("The property '" + name.trim() + "' is not defined for the feature type '" +
                            typeName + "' or its subtypes.");
                }
            }
        }

        private boolean allowsMembers(Property property) {
            return isAddress(property)
                    || (property.getTargetFeature().isEmpty() && property.getTargetGeometry().isEmpty());
        }

        private boolean isAddress(Property property) {
            return property.getTargetFeature()
                    .map(FeatureType::getName)
                    .filter(ADDRESS::equals)
                    .isPresent();
        }

        private Stream<Property> getMembers(Property property) {
            if (isAddress(property)) {
                return property.getTargetFeature().orElseThrow().getProperties().values().stream()
                        .filter(member -> !OBJECT_ID.equals(member.getName()));
            }

            return Stream.concat(property.getProperties().values().stream(),
                    property.getType().map(DataType::getProperties).orElse(Map.of()).values().stream());
        }

        private Name parseGenericName(String name) throws RuleException {
            PathPattern path = PathPattern.of(name, schemaMapping);
            NamePattern pattern = path.getSteps().getFirst();
            if (path.size() > 1 || !pattern.isGeneric() || pattern.hasWildcard()) {
                throw new RuleException("The name '" + name.trim() + "' of the feature type '" + typeName +
                        "' must be the name of a generic attribute without wildcard.");
            }

            return Name.of(pattern.getLocalName(), Namespaces.GENERICS);
        }
    }
}
