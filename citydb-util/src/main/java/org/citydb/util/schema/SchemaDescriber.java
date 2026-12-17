/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.schema;

import org.citydb.database.DatabaseConstants;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.schema.*;
import org.citydb.database.util.StatisticsHelper;
import org.citydb.database.util.StatisticsHelper.GenericAttributeInfo;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.common.PrefixedName;
import org.citydb.util.report.options.FeatureScope;
import org.citydb.util.schema.PropertyDescription.Multiplicity;

import java.sql.SQLException;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class SchemaDescriber {
    private static final String ADE_HOOK_PREFIX = "ADEOf";
    private static final Set<SimpleType> COMPARABLE_TYPES = EnumSet.of(SimpleType.BOOLEAN, SimpleType.INTEGER,
            SimpleType.DOUBLE, SimpleType.STRING, SimpleType.TIMESTAMP);
    private static final Set<SimpleType> ARRAY_TYPES = EnumSet.of(SimpleType.ARRAY, SimpleType.BOOLEAN_ARRAY,
            SimpleType.INTEGER_ARRAY, SimpleType.DOUBLE_ARRAY, SimpleType.STRING_ARRAY);

    private final DatabaseDescription database;
    private final SchemaMapping schemaMapping;
    private final StatisticsHelper statisticsHelper;
    private final List<Type<?>> types;
    private final Map<Type<?>, List<String>> subTypes;
    private final boolean hasMultiplicity;

    private SchemaDescriber(DatabaseDescription database, SchemaMapping schemaMapping,
                            StatisticsHelper statisticsHelper) {
        this.database = database;
        this.schemaMapping = schemaMapping;
        this.statisticsHelper = statisticsHelper;
        types = getTypes();
        subTypes = getSubTypes();
        hasMultiplicity = types.stream()
                .flatMap(type -> type.getDeclaredProperties().values().stream())
                .anyMatch(property -> property.getMinOccurs().isPresent() || property.getMaxOccurs().isPresent());
    }

    public static SchemaDescriber of(DatabaseAdapter adapter) {
        return new SchemaDescriber(
                new DatabaseDescription(DatabaseConstants.CITYDB_NAME, adapter.getDatabaseMetadata().getVersion()),
                adapter.getSchemaAdapter().getSchemaMapping(),
                adapter.getSchemaAdapter().getStatisticsHelper());
    }

    public DatabaseDescription getDatabase() {
        return database;
    }

    public List<TypeDescription> describe() {
        return types.stream()
                .filter(type -> !isADEHook(type))
                .map(this::describe)
                .toList();
    }

    public TypeDescription describe(Type<?> type) {
        return new TypeDescription(
                getName(type),
                type instanceof FeatureType ? TypeDescription.Kind.FEATURE_TYPE : TypeDescription.Kind.DATA_TYPE,
                type instanceof FeatureType featureType ? Optional.of(featureType.getId()) : Optional.empty(),
                type.getDescription(),
                type.isAbstract(),
                type instanceof FeatureType featureType && featureType.isTopLevel(),
                type instanceof DataType dataType ? getValueType(dataType, COMPARABLE_TYPES) : Optional.empty(),
                type instanceof DataType dataType ? getValueType(dataType, ARRAY_TYPES) : Optional.empty(),
                type instanceof DataType dataType ? getValueProperty(dataType) : Optional.empty(),
                type.getSuperType().map(this::getName),
                subTypes.getOrDefault(type, List.of()),
                describeProperties(type),
                Optional.empty());
    }

    public List<TypeDescription> describeWithSuperTypes(Collection<Type<?>> types) {
        Set<Type<?>> requested = new LinkedHashSet<>(types);
        Set<Type<?>> superTypes = new TreeSet<>(Comparator.comparing(this::getName));
        for (Type<?> type : requested) {
            type.getSuperType().ifPresent(superType -> superType.getTypeHierarchy().stream()
                    .filter(candidate -> !requested.contains(candidate))
                    .forEach(superTypes::add));
        }

        return Stream.concat(requested.stream(), superTypes.stream())
                .map(this::describe)
                .toList();
    }

    public Map<String, List<GenericAttributeDescription>> describeGenericAttributes(FeatureScope scope) throws SQLException {
        return describeGenericAttributes(getFeatureTypes(types), List.of(), scope);
    }

    public Map<String, List<GenericAttributeDescription>> describeGenericAttributes(Collection<Type<?>> types,
                                                                                    FeatureScope scope) throws SQLException {
        List<FeatureType> featureTypes = getFeatureTypes(types);
        return featureTypes.isEmpty() ? Map.of() : describeGenericAttributes(featureTypes, featureTypes, scope);
    }

    public Type<?> resolve(PrefixedName name) throws SchemaException {
        List<Type<?>> candidates;
        if (name.getPrefix().isEmpty() && name.getNamespace().equals(Namespaces.EMPTY_NAMESPACE)) {
            candidates = types.stream()
                    .filter(type -> type.getName().getLocalName().equalsIgnoreCase(name.getLocalName()))
                    .toList();
        } else {
            Name resolved = schemaMapping.resolvePrefixedName(name);
            if (schemaMapping.getNamespace(resolved) == Namespace.UNDEFINED) {
                throw new SchemaException("The namespace of the type '" + name + "' is not defined.");
            }

            candidates = types.stream()
                    .filter(type -> type.getName().equals(resolved))
                    .toList();
        }

        if (candidates.isEmpty()) {
            throw new SchemaException("The type '" + name + "' is not defined.");
        } else if (candidates.size() > 1) {
            throw new SchemaException("The type name '" + name + "' is ambiguous. Candidates are: " +
                    candidates.stream().map(this::getName).collect(Collectors.joining(", ")) + ".");
        }

        return candidates.get(0);
    }

    private Map<String, List<GenericAttributeDescription>> describeGenericAttributes(List<FeatureType> featureTypes,
                                                                                     List<FeatureType> filter,
                                                                                     FeatureScope scope) throws SQLException {
        List<GenericAttributeInfo> attributes = statisticsHelper.getGenericAttributeInfo(scope == FeatureScope.ACTIVE
                ? StatisticsHelper.FeatureScope.ACTIVE
                : StatisticsHelper.FeatureScope.ALL, filter);

        Map<String, List<GenericAttributeDescription>> result = new LinkedHashMap<>();
        for (FeatureType featureType : featureTypes) {
            // the same features as selected by a filter on the feature type
            Set<Integer> objectClassIds = schemaMapping.getObjectClassIds(featureType);
            result.put(getName(featureType), describeGenericAttributes(attributes.stream()
                    .filter(attribute -> objectClassIds.contains(attribute.featureType().getId()))
                    .toList()));
        }

        return result;
    }

    private List<GenericAttributeDescription> describeGenericAttributes(List<GenericAttributeInfo> attributes) {
        Map<String, Set<String>> types = new TreeMap<>();
        Map<String, Map<String, Set<String>>> members = new HashMap<>();
        for (GenericAttributeInfo attribute : attributes) {
            Map<String, Set<String>> target = attribute.set().isPresent()
                    ? members.computeIfAbsent(getGenericName(attribute.set().get()), k -> new TreeMap<>())
                    : types;
            target.computeIfAbsent(getGenericName(attribute.name()), k -> new TreeSet<>())
                    .add(getName(attribute.dataType()));
        }

        return types.entrySet().stream()
                .map(entry -> new GenericAttributeDescription(entry.getKey(), List.copyOf(entry.getValue()),
                        members.getOrDefault(entry.getKey(), Map.of()).entrySet().stream()
                                .map(member -> new GenericAttributeDescription(member.getKey(),
                                        List.copyOf(member.getValue()), List.of()))
                                .toList()))
                .toList();
    }

    private List<FeatureType> getFeatureTypes(Collection<Type<?>> types) {
        return types.stream()
                .filter(FeatureType.class::isInstance)
                .map(FeatureType.class::cast)
                .toList();
    }

    private List<PropertyDescription> describeProperties(Type<?> type) {
        Map<Name, String> declaringTypes = new HashMap<>();
        for (Type<?> candidate : type.getTypeHierarchy()) {
            String name = getName(candidate);
            candidate.getDeclaredProperties().keySet().forEach(property -> declaringTypes.putIfAbsent(property, name));
        }

        return getProperties(type).stream()
                .map(property -> describe(property, declaringTypes.get(property.getName())))
                .toList();
    }

    private PropertyDescription describe(Property property, String declaredIn) {
        return new PropertyDescription(
                getName(property),
                declaredIn,
                property.getDescription(),
                property.getType().map(this::getName),
                getTarget(property),
                property.getRelationType(),
                getValueType(property, COMPARABLE_TYPES),
                getValueType(property, ARRAY_TYPES),
                getMultiplicity(property),
                property.getProperties().values().stream()
                        .map(child -> describe(child, declaredIn))
                        .toList());
    }

    private List<Type<?>> getTypes() {
        Comparator<Type<?>> comparator = Comparator.comparing(this::getName);
        return Stream.<Type<?>>concat(
                schemaMapping.getFeatureTypes().stream()
                        .filter(type -> type != FeatureType.UNDEFINED)
                        .sorted(comparator),
                schemaMapping.getDataTypes().stream()
                        .filter(type -> type != DataType.UNDEFINED)
                        .sorted(comparator)).toList();
    }

    private Map<Type<?>, List<String>> getSubTypes() {
        Map<Type<?>, List<String>> subTypes = new HashMap<>();
        for (Type<?> type : types) {
            type.getSuperType().ifPresent(superType ->
                    subTypes.computeIfAbsent(superType, k -> new ArrayList<>()).add(getName(type)));
        }

        subTypes.replaceAll((type, names) -> List.copyOf(names));
        return subTypes;
    }

    private List<Property> getProperties(Type<?> type) {
        Map<String, List<Property>> propertiesByNamespace = new LinkedHashMap<>();
        for (Property property : type.getProperties().values()) {
            propertiesByNamespace.computeIfAbsent(property.getName().getNamespace(), k -> new ArrayList<>())
                    .add(property);
        }

        List<Property> deprecated = propertiesByNamespace.remove(Namespaces.DEPRECATED);
        if (deprecated != null) {
            propertiesByNamespace.put(Namespaces.DEPRECATED, deprecated);
        }

        return propertiesByNamespace.values().stream()
                .flatMap(List::stream)
                .toList();
    }

    private Optional<SimpleType> getValueType(ValueObject object, Set<SimpleType> candidates) {
        Set<ValueObject> visited = new HashSet<>();
        while (object != null && visited.add(object)) {
            Value value = object.getValue().orElse(null);
            if (value == null) {
                object = object instanceof Property property ? property.getType().orElse(null) : null;
            } else if (value.getColumn().isPresent()) {
                return value.getColumn()
                        .map(Column::getType)
                        .filter(candidates::contains)
                        .map(SimpleType.class::cast);
            } else {
                object = value.getProperty().orElse(null);
            }
        }

        return Optional.empty();
    }

    private Optional<String> getValueProperty(DataType type) {
        return type.getValue()
                .flatMap(Value::getProperty)
                .map(this::getName);
    }

    private Optional<String> getTarget(Property property) {
        return property.getTargetFeature()
                .map(this::getName)
                .or(() -> property.getTargetGeometry().map(GeometryType::getIdentifier))
                .or(() -> property.getValue()
                        .flatMap(Value::getColumn)
                        .map(Column::getType)
                        .filter(GeometryType.class::isInstance)
                        .map(ColumnType::getIdentifier));
    }

    private Optional<Multiplicity> getMultiplicity(Property property) {
        if (!hasMultiplicity) {
            return Optional.empty();
        }

        return Optional.of(new Multiplicity(
                property.getMinOccurs().orElse(0),
                property.getMaxOccurs().orElse(Multiplicity.UNBOUNDED)));
    }

    private boolean isADEHook(Type<?> type) {
        return type instanceof DataType && type.getName().getLocalName().startsWith(ADE_HOOK_PREFIX);
    }

    private String getGenericName(String name) {
        return schemaMapping.getPrefixedName(Name.of(name, Namespaces.GENERICS));
    }

    private String getName(SchemaObject object) {
        return schemaMapping.getPrefixedName(object.getName());
    }
}
