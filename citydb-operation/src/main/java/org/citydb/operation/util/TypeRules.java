/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.util;

import org.citydb.database.schema.FeatureType;
import org.citydb.database.schema.SchemaMapping;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.common.PrefixedName;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

public class TypeRules<T> {
    public static final Name ROOT_TYPE = Name.of("AbstractFeature", Namespaces.CORE);

    private final SchemaMapping schemaMapping;
    private final Map<FeatureType, T> rules;
    private final Map<Name, List<T>> resolved = new ConcurrentHashMap<>();

    @FunctionalInterface
    public interface Parser<O, T> {
        T parse(PrefixedName typeName, FeatureType featureType, O options) throws RuleException;
    }

    private TypeRules(SchemaMapping schemaMapping, Map<FeatureType, T> rules) {
        this.schemaMapping = schemaMapping;
        this.rules = rules;
    }

    public static <O, T> TypeRules<T> of(Map<PrefixedName, O> options, SchemaMapping schemaMapping, Parser<O, T> parser) throws RuleException {
        Map<FeatureType, T> rules = new HashMap<>();
        if (options != null) {
            for (Map.Entry<PrefixedName, O> entry : options.entrySet()) {
                PrefixedName typeName = entry.getKey();
                FeatureType featureType = typeName != null
                        ? schemaMapping.getFeatureType(typeName, true)
                        : FeatureType.UNDEFINED;

                if (featureType == FeatureType.UNDEFINED) {
                    throw new RuleException("The feature type '" + typeName + "' is undefined.");
                } else if (rules.containsKey(featureType)) {
                    throw new RuleException("The feature type '" + typeName + "' is used in more than one rule.");
                }

                rules.put(featureType, parser.parse(typeName, featureType, entry.getValue()));
            }
        }

        return new TypeRules<>(schemaMapping, rules);
    }

    public boolean isEmpty() {
        return rules.isEmpty();
    }

    public <V> V lookup(Name featureType, Function<T, V> value) {
        if (rules.isEmpty()) {
            return null;
        }

        for (T rule : resolved.computeIfAbsent(featureType != null ? featureType : ROOT_TYPE, this::resolve)) {
            V result = value.apply(rule);
            if (result != null) {
                return result;
            }
        }

        return null;
    }

    private List<T> resolve(Name name) {
        FeatureType featureType = schemaMapping.getFeatureType(name);
        if (featureType == FeatureType.UNDEFINED) {
            featureType = schemaMapping.getFeatureType(ROOT_TYPE);
        }

        List<T> hierarchy = new ArrayList<>();
        for (FeatureType type : featureType.getTypeHierarchy()) {
            T rule = rules.get(type);
            if (rule != null) {
                hierarchy.add(rule);
            }
        }

        return hierarchy;
    }
}
