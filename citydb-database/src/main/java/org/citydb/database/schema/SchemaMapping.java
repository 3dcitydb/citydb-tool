/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.database.schema;

import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.common.PrefixedName;

import java.util.*;

public class SchemaMapping {
    public static final String TARGET_OBJECTCLASS_ID = "@target.objectclass_id@";

    private final Map<Integer, Namespace> namespacesById = new HashMap<>();
    private final Map<String, Namespace> namespacesByURI = new HashMap<>();
    private final Map<String, Namespace> namespacesByAlias = new HashMap<>();
    private final Map<Integer, DataType> dataTypesById = new HashMap<>();
    private final Map<Name, DataType> dataTypesByName = new HashMap<>();
    private final Map<Integer, FeatureType> featureTypesById = new HashMap<>();
    private final Map<Name, FeatureType> featureTypesByName = new HashMap<>();

    SchemaMapping() {
    }

    public Collection<Namespace> getNamespaces() {
        return namespacesById.values();
    }

    public Namespace getNamespace(int id) {
        return namespacesById.getOrDefault(id, Namespace.UNDEFINED);
    }

    public Namespace getNamespace(Name name) {
        return getNamespaceByURI(name.getNamespace());
    }

    public Namespace getNamespaceByURI(String namespace) {
        return namespacesByURI.getOrDefault(Namespaces.ensureNonNull(namespace), Namespace.UNDEFINED);
    }

    public Namespace getNamespaceByAlias(String alias) {
        return namespacesByAlias.getOrDefault(alias, Namespace.UNDEFINED);
    }

    void addNamespace(Namespace namespace) {
        namespacesById.put(namespace.getId(), namespace);
        namespacesByURI.put(namespace.getURI(), namespace);
        namespace.getAlias().ifPresent(alias -> namespacesByAlias.put(alias, namespace));
    }

    public String getPrefixedName(Name name) {
        return getNamespace(name).getAlias()
                .map(alias -> alias + ":" + name.getLocalName())
                .orElse(name.getLocalName());
    }

    public Name resolvePrefixedName(PrefixedName name) {
        return name.getNamespace().equals(Namespaces.EMPTY_NAMESPACE)
                ? Name.of(name.getLocalName(), getNamespaceByAlias(name.getPrefix().orElse(null)).getURI())
                : Name.of(name.getLocalName(), name.getNamespace());
    }

    public Collection<DataType> getDataTypes() {
        return dataTypesById.values();
    }

    public DataType getDataType(int id) {
        return dataTypesById.getOrDefault(id, DataType.UNDEFINED);
    }

    public DataType getDataType(Name name) {
        return dataTypesByName.getOrDefault(name, DataType.UNDEFINED);
    }

    public DataType getDataType(String localName, String namespace) {
        return getDataType(Name.of(localName, namespace));
    }

    public DataType getDataType(PrefixedName name) {
        return name != null
                ? getDataType(resolvePrefixedName(name))
                : DataType.UNDEFINED;
    }

    void addDataType(DataType dataType) {
        dataTypesById.put(dataType.getId(), dataType);
        dataTypesByName.put(dataType.getName(), dataType);
    }

    public Collection<FeatureType> getFeatureTypes() {
        return featureTypesById.values();
    }

    public FeatureType getFeatureType(int id) {
        return featureTypesById.getOrDefault(id, FeatureType.UNDEFINED);
    }

    public FeatureType getFeatureType(Name name) {
        return featureTypesByName.getOrDefault(name, FeatureType.UNDEFINED);
    }

    public FeatureType getFeatureType(String localName, String namespace) {
        return getFeatureType(Name.of(localName, namespace));
    }

    public FeatureType getFeatureType(PrefixedName name) {
        return name != null
                ? getFeatureType(resolvePrefixedName(name))
                : FeatureType.UNDEFINED;
    }

    public FeatureType getFeatureType(PrefixedName name, boolean lenient) {
        FeatureType featureType = getFeatureType(name);
        if (featureType == FeatureType.UNDEFINED
                && lenient
                && name.getPrefix().isEmpty()
                && name.getNamespace().equals(Namespaces.EMPTY_NAMESPACE)) {
            featureType = featureTypesById.values().stream()
                    .filter(type -> type.getName().getLocalName().equalsIgnoreCase(name.getLocalName()))
                    .findFirst().orElse(FeatureType.UNDEFINED);
        }

        return featureType;
    }

    void addFeatureType(FeatureType featureType) {
        featureTypesById.put(featureType.getId(), featureType);
        featureTypesByName.put(featureType.getName(), featureType);
    }

    public FeatureType getSuperType(Collection<FeatureType> featureTypes) {
        if (featureTypes != null && !featureTypes.isEmpty()) {
            Iterator<FeatureType> iterator = featureTypes.iterator();
            List<FeatureType> superTypes = new ArrayList<>(iterator.next().getTypeHierarchy());
            while (iterator.hasNext()) {
                superTypes.retainAll(iterator.next().getTypeHierarchy());
            }

            return !superTypes.isEmpty() ? superTypes.get(0) : FeatureType.UNDEFINED;
        } else {
            return FeatureType.UNDEFINED;
        }
    }

    public Set<Integer> getObjectClassIds(FeatureType featureType) {
        return getObjectClassIds(List.of(featureType));
    }

    public Set<Integer> getObjectClassIds(Collection<FeatureType> featureTypes) {
        Set<Integer> ids = new HashSet<>();
        for (FeatureType featureType : featureTypes) {
            if (featureType.isAbstract()) {
                featureTypesById.values().stream()
                        .filter(candidate -> !candidate.isAbstract() && candidate.isSubTypeOf(featureType))
                        .forEach(subType -> ids.add(subType.getId()));
            } else {
                ids.add(featureType.getId());
            }
        }

        return ids;
    }
}
