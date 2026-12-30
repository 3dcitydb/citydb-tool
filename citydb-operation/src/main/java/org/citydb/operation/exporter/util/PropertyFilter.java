/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.exporter.util;

import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.feature.Feature;
import org.citydb.model.property.Attribute;
import org.citydb.model.property.DataType;
import org.citydb.model.property.RelationType;
import org.citydb.model.walker.ModelWalker;
import org.citydb.operation.exporter.property.PropertyStub;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class PropertyFilter {
    private static final Name IDENTIFIER = Name.of("identifier", Namespaces.CORE);
    private static final List<Name> IDENTIFIER_CODE_SPACE = List.of(IDENTIFIER,
            Name.of("codeSpace", Namespaces.CORE));
    private static final Name ENVELOPE = Name.of("envelope", Namespaces.CORE);
    private static final Name LAST_MODIFICATION_DATE = Name.of("lastModificationDate", Namespaces.CORE);
    private static final Name UPDATING_PERSON = Name.of("updatingPerson", Namespaces.CORE);
    private static final Name REASON_FOR_UPDATE = Name.of("reasonForUpdate", Namespaces.CORE);
    private static final Name LINEAGE = Name.of("lineage", Namespaces.CORE);
    private static final Name CREATION_DATE = Name.of("creationDate", Namespaces.CORE);
    private static final Name TERMINATION_DATE = Name.of("terminationDate", Namespaces.CORE);
    private static final Name VALID_FROM = Name.of("validFrom", Namespaces.CORE);
    private static final Name VALID_TO = Name.of("validTo", Namespaces.CORE);

    private final PropertyProjection projection;
    private boolean hasRemovedGeometry;

    public PropertyFilter(PropertyProjection projection) {
        this.projection = Objects.requireNonNull(projection, "The property projection must not be null.");
    }

    public boolean isEnabled() {
        return !projection.isEmpty();
    }

    public boolean isExcluded(Name featureType, Name property) {
        return projection.isExcluded(featureType, property);
    }

    public PropertyProjection.Decision getDecision(Name featureType, List<Name> path) {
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
        feature.accept(new ModelWalker() {
            @Override
            public void visit(Feature feature) {
                Name type = feature.getFeatureType();
                if (isExcluded(type, IDENTIFIER)) {
                    feature.setIdentifier(null).setIdentifierCodeSpace(null);
                } else if (getDecision(type, IDENTIFIER_CODE_SPACE) == PropertyProjection.Decision.EXCLUDE) {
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

                if (feature.hasAttributes()) {
                    renameAttributes(feature, projection.getRename(type));
                }

                super.visit(feature);
            }
        });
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
