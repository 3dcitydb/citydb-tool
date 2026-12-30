/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.exporter.util;

import org.citydb.model.address.Address;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.feature.Feature;
import org.citydb.model.property.AddressProperty;
import org.citydb.model.property.Attribute;
import org.citydb.model.property.DataType;
import org.citydb.model.property.RelationType;
import org.citydb.model.walker.ModelWalker;
import org.citydb.operation.exporter.property.PropertyStub;
import org.citydb.operation.exporter.util.PropertyProjection.Decision;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

public class PropertyFilter {
    private static final Name IDENTIFIER = Name.of("identifier", Namespaces.CORE);
    private static final Name CODE_SPACE = Name.of("codeSpace", Namespaces.CORE);
    private static final Name ENVELOPE = Name.of("envelope", Namespaces.CORE);
    private static final Name LAST_MODIFICATION_DATE = Name.of("lastModificationDate", Namespaces.CORE);
    private static final Name UPDATING_PERSON = Name.of("updatingPerson", Namespaces.CORE);
    private static final Name REASON_FOR_UPDATE = Name.of("reasonForUpdate", Namespaces.CORE);
    private static final Name LINEAGE = Name.of("lineage", Namespaces.CORE);
    private static final Name CREATION_DATE = Name.of("creationDate", Namespaces.CORE);
    private static final Name TERMINATION_DATE = Name.of("terminationDate", Namespaces.CORE);
    private static final Name VALID_FROM = Name.of("validFrom", Namespaces.CORE);
    private static final Name VALID_TO = Name.of("validTo", Namespaces.CORE);
    private static final Name MULTI_POINT = Name.of("multiPoint", Namespaces.CORE);
    private static final Map<Name, Consumer<Address>> ADDRESS_TEXT_FIELDS = Map.of(
            Name.of("street", Namespaces.CORE), address -> address.setStreet(null),
            Name.of("houseNumber", Namespaces.CORE), address -> address.setHouseNumber(null),
            Name.of("poBox", Namespaces.CORE), address -> address.setPoBox(null),
            Name.of("zipCode", Namespaces.CORE), address -> address.setZipCode(null),
            Name.of("city", Namespaces.CORE), address -> address.setCity(null),
            Name.of("state", Namespaces.CORE), address -> address.setState(null),
            Name.of("country", Namespaces.CORE), address -> address.setCountry(null));

    private final PropertyProjection projection;
    private final boolean rootOnly;
    private boolean hasRemovedGeometry;

    public PropertyFilter(PropertyProjection projection, boolean rootOnly) {
        this.projection = Objects.requireNonNull(projection, "The property projection must not be null.");
        this.rootOnly = rootOnly;
    }

    public boolean isEnabled() {
        return !projection.isEmpty();
    }

    public boolean isRootOnly() {
        return rootOnly;
    }

    public boolean isExcluded(Name featureType, Name property) {
        return projection.isExcluded(featureType, property);
    }

    public Decision getDecision(Name featureType, List<Name> path) {
        return projection.getDecision(featureType, path);
    }

    public void removed(PropertyStub propertyStub) {
        if (propertyStub.getGeometryId() != null
                || propertyStub.getImplicitGeometryId() != null
                || (propertyStub.getDataType() == DataType.FEATURE_PROPERTY
                && propertyStub.getRelationType() == RelationType.CONTAINS)) {
            hasRemovedGeometry = true;
        }
    }

    boolean hasRemovedGeometry() {
        return hasRemovedGeometry;
    }

    void apply(Feature feature) {
        if (rootOnly) {
            applyTo(feature);
        } else {
            feature.accept(new ModelWalker() {
                @Override
                public void visit(Feature feature) {
                    applyTo(feature);
                    super.visit(feature);
                }
            });
        }
    }

    private void applyTo(Feature feature) {
        Name type = feature.getFeatureType();
        if (isExcluded(type, IDENTIFIER)) {
            feature.setIdentifier(null).setIdentifierCodeSpace(null);
        } else if (getDecision(type, List.of(IDENTIFIER, CODE_SPACE)) == Decision.EXCLUDE) {
            feature.setIdentifierCodeSpace(null);
        }

        if (isExcluded(type, ENVELOPE)) {
            feature.setEnvelope(null);
        }

        if (isExcluded(type, LAST_MODIFICATION_DATE)) {
            feature.setLastModificationDate(null);
        }

        if (isExcluded(type, UPDATING_PERSON)) {
            feature.setUpdatingPerson(null);
        }

        if (isExcluded(type, REASON_FOR_UPDATE)) {
            feature.setReasonForUpdate(null);
        }

        if (isExcluded(type, LINEAGE)) {
            feature.setLineage(null);
        }

        if (isExcluded(type, CREATION_DATE)) {
            feature.setCreationDate(null);
        }

        if (isExcluded(type, TERMINATION_DATE)) {
            feature.setTerminationDate(null);
        }

        if (isExcluded(type, VALID_FROM)) {
            feature.setValidFrom(null);
        }

        if (isExcluded(type, VALID_TO)) {
            feature.setValidTo(null);
        }

        if (feature.hasAddresses()) {
            for (AddressProperty property : feature.getAddresses().getAll()) {
                filterAddress(property, type);
            }
        }

        if (feature.hasAttributes()) {
            renameAttributes(feature, projection.getRename(type));
        }
    }

    private void filterAddress(AddressProperty property, Name featureType) {
        Address address = property.getObject().orElse(null);
        if (address == null || getDecision(featureType, List.of(property.getName())) == Decision.KEEP) {
            return;
        }

        boolean hasExcludedText = false;
        for (Map.Entry<Name, Consumer<Address>> entry : ADDRESS_TEXT_FIELDS.entrySet()) {
            if (isExcluded(featureType, property, entry.getKey())) {
                entry.getValue().accept(address);
                hasExcludedText = true;
            }
        }

        if (hasExcludedText) {
            address.setFreeText(null).setGenericContent(null).setGenericContentMimeType(null);
        }

        if (isExcluded(featureType, property, MULTI_POINT)) {
            address.setMultiPoint(null);
        }

        if (isExcluded(featureType, property, IDENTIFIER)) {
            address.setIdentifier(null).setIdentifierCodeSpace(null);
        } else if (isExcluded(featureType, property, IDENTIFIER, CODE_SPACE)) {
            address.setIdentifierCodeSpace(null);
        }

        if (isEmpty(address)) {
            property.removeFromParent();
        }
    }

    private boolean isExcluded(Name featureType, AddressProperty property, Name... members) {
        List<Name> path = new ArrayList<>();
        path.add(property.getName());
        path.addAll(List.of(members));
        return getDecision(featureType, path) == Decision.EXCLUDE;
    }

    private boolean isEmpty(Address address) {
        return Stream.of(address.getStreet(), address.getHouseNumber(), address.getPoBox(), address.getZipCode(),
                        address.getCity(), address.getState(), address.getCountry(), address.getFreeText(),
                        address.getGenericContent(), address.getMultiPoint(), address.getIdentifier())
                .allMatch(Optional::isEmpty);
    }

    private void renameAttributes(Feature feature, Map<Name, Name> rename) {
        if (!rename.isEmpty()) {
            List<Attribute> renamed = new ArrayList<>();
            for (Map.Entry<Name, Name> entry : rename.entrySet()) {
                for (Attribute attribute : feature.getAttributes().remove(entry.getKey())) {
                    attribute.setName(entry.getValue());
                    renamed.add(attribute);
                }
            }

            feature.getAttributes().addAll(renamed);
        }
    }

    public void reset() {
        hasRemovedGeometry = false;
    }
}
