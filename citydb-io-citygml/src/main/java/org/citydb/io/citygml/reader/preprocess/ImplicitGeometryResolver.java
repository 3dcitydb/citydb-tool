/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader.preprocess;

import org.citydb.core.exception.UncheckedException;
import org.citydb.core.function.CheckedFunction;
import org.citydb.io.citygml.builder.ModelBuildException;
import org.citydb.io.citygml.reader.util.FeatureHelper;
import org.citydb.io.reader.options.ImplicitGeometryScope;
import org.citydb.model.property.ImplicitGeometryDescriptor;
import org.citygml4j.core.model.core.AbstractAppearanceProperty;
import org.citygml4j.core.model.core.AbstractFeature;
import org.citygml4j.core.model.core.ImplicitGeometry;
import org.citygml4j.core.visitor.ObjectWalker;
import org.xmlobjects.gml.model.geometry.AbstractGeometry;
import org.xmlobjects.gml.model.geometry.Envelope;
import org.xmlobjects.gml.model.geometry.GeometryProperty;
import org.xmlobjects.gml.util.Matrices;
import org.xmlobjects.gml.util.matrix.Matrix;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public class ImplicitGeometryResolver {
    private final Map<String, ImplicitGeometry> implicitGeometries = new ConcurrentHashMap<>();
    private final Map<String, org.citydb.model.geometry.ImplicitGeometry> converted = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<ImplicitGeometryDescriptor>> descriptors = new ConcurrentHashMap<>();
    private final Map<String, Envelope> envelopes = new ConcurrentHashMap<>();

    private ImplicitGeometryScope scope = ImplicitGeometryScope.GLOBAL;
    private boolean retainState;

    ImplicitGeometryResolver() {
    }

    ImplicitGeometryResolver withScope(ImplicitGeometryScope scope) {
        this.scope = scope != null ? scope : ImplicitGeometryScope.GLOBAL;
        return this;
    }

    ImplicitGeometryResolver retainState(boolean retainState) {
        this.retainState = retainState;
        return this;
    }

    public boolean hasImplicitGeometries() {
        // in contrast to the implicit geometries, the envelopes are kept after the conversion
        return !envelopes.isEmpty();
    }

    Collection<ImplicitGeometry> getImplicitGeometries() {
        return implicitGeometries.values();
    }

    public ImplicitGeometryDescriptor getDescriptor(String objectId) {
        CompletableFuture<ImplicitGeometryDescriptor> future = descriptors.get(objectId);
        return future != null ? future.join() : null;
    }

    public org.citydb.model.geometry.ImplicitGeometry getOrConvert(String objectId, Converter converter) throws ModelBuildException {
        boolean cacheResult = retainState || scope == ImplicitGeometryScope.TOP_LEVEL_FEATURE;
        if (cacheResult) {
            try {
                org.citydb.model.geometry.ImplicitGeometry cached = converted.computeIfAbsent(objectId, k -> {
                    try {
                        return consumeAndConvert(k, converter);
                    } catch (Exception e) {
                        throw UncheckedException.wrap(e);
                    }
                });

                return cached != null ? cached.copy() : null;
            } catch (UncheckedException e) {
                throw UncheckedException.unwrap(e, ModelBuildException.class);
            }
        } else {
            org.citydb.model.geometry.ImplicitGeometry cached = converted.remove(objectId);
            return cached != null ? cached : consumeAndConvert(objectId, converter);
        }
    }

    private org.citydb.model.geometry.ImplicitGeometry consumeAndConvert(String objectId, Converter converter) throws ModelBuildException {
        ImplicitGeometry source = implicitGeometries.remove(objectId);
        if (source != null) {
            try {
                org.citydb.model.geometry.ImplicitGeometry target = converter.apply(source);
                if (target != null) {
                    complete(objectId, ImplicitGeometryDescriptor.of(target));
                }

                return target;
            } catch (Exception e) {
                fail(objectId, e);
                throw e;
            }
        }

        return null;
    }

    public Envelope computeEnvelope(ImplicitGeometry implicitGeometry) {
        Envelope envelope = new Envelope();
        if (implicitGeometry.getRelativeGeometry() != null
                && implicitGeometry.getRelativeGeometry().getHref() != null) {
            String objectId = FeatureHelper.getIdFromReference(implicitGeometry.getRelativeGeometry().getHref());
            Envelope relative = envelopes.get(objectId);

            if (relative != null
                    && relative.getDimension() > 1
                    && implicitGeometry.getTransformationMatrix() != null
                    && implicitGeometry.getReferencePoint() != null
                    && implicitGeometry.getReferencePoint().getObject() != null) {
                Matrix matrix = implicitGeometry.getTransformationMatrix().getValue().copy();

                List<Double> point = implicitGeometry.getReferencePoint().getObject().toCoordinateList3D();
                if (!point.isEmpty()) {
                    matrix.set(0, 3, matrix.get(0, 3) + point.get(0));
                    matrix.set(1, 3, matrix.get(1, 3) + point.get(1));
                    matrix.set(2, 3, matrix.get(2, 3) + point.get(2));
                }

                List<Double> lowerCorner = relative.getLowerCorner().toCoordinateList3D();
                List<Double> upperCorner = relative.getUpperCorner().toCoordinateList3D();
                for (int x = 0; x < 2; x++) {
                    for (int y = 0; y < 2; y++) {
                        for (int z = 0; z < 2; z++) {
                            List<Double> corner = Arrays.asList(
                                    x == 0 ? lowerCorner.get(0) : upperCorner.get(0),
                                    y == 0 ? lowerCorner.get(1) : upperCorner.get(1),
                                    z == 0 ? lowerCorner.get(2) : upperCorner.get(2));
                            envelope.include(Matrices.transform3D(corner, matrix));
                        }
                    }
                }
            } else if (implicitGeometry.getReferencePoint() != null
                    && implicitGeometry.getReferencePoint().getObject() != null) {
                List<Double> point = implicitGeometry.getReferencePoint().getObject().toCoordinateList3D();
                if (!point.isEmpty()) {
                    if (implicitGeometry.getTransformationMatrix() != null) {
                        Matrix matrix = implicitGeometry.getTransformationMatrix().getValue();
                        point.set(0, point.get(0) + matrix.get(0, 3));
                        point.set(1, point.get(1) + matrix.get(1, 3));
                        point.set(2, point.get(2) + matrix.get(2, 3));
                    }

                    envelope.include(point);
                }
            }
        }

        return envelope;
    }

    void collectImplicitGeometries(AbstractFeature feature) {
        feature.accept(new ObjectWalker() {
            @Override
            public void visit(ImplicitGeometry implicitGeometry) {
                if (implicitGeometry.getRelativeGeometry() != null
                        && implicitGeometry.getRelativeGeometry().isSetInlineObject()
                        && implicitGeometry.getRelativeGeometry().getObject().getId() != null) {
                    AbstractGeometry geometry = implicitGeometry.getRelativeGeometry().getObject();
                    ImplicitGeometry template = new ImplicitGeometry(new GeometryProperty<>(geometry));
                    if (implicitGeometry.isSetAppearances()) {
                        implicitGeometry.getAppearances().stream()
                                .filter(AbstractAppearanceProperty::isSetInlineObject)
                                .forEach(template.getAppearances()::add);
                    }

                    implicitGeometries.put(geometry.getId(), template);
                    descriptors.putIfAbsent(geometry.getId(), new CompletableFuture<>());
                    envelopes.put(geometry.getId(), geometry.computeEnvelope());
                }
            }
        });
    }

    void removeTemplateGeometries(AbstractFeature feature) {
        feature.accept(new ObjectWalker() {
            @Override
            public void visit(ImplicitGeometry implicitGeometry) {
                if (implicitGeometry.getRelativeGeometry() != null
                        && implicitGeometry.getRelativeGeometry().isSetInlineObject()
                        && implicitGeometry.getRelativeGeometry().getObject().getId() != null) {
                    String objectId = FeatureHelper.getOrCreateId(implicitGeometry.getRelativeGeometry().getObject());
                    implicitGeometry.getRelativeGeometry().setHref("#" + objectId);
                    implicitGeometry.getRelativeGeometry().setInlineObject(null);
                    implicitGeometry.getRelativeGeometry().setReferencedObject(null);
                }
            }
        });
    }

    private void complete(String objectId, ImplicitGeometryDescriptor descriptor) {
        CompletableFuture<ImplicitGeometryDescriptor> future = descriptors.get(objectId);
        if (future != null) {
            future.complete(descriptor);
        }
    }

    private void fail(String objectId, Throwable cause) {
        CompletableFuture<ImplicitGeometryDescriptor> future = descriptors.get(objectId);
        if (future != null) {
            future.completeExceptionally(cause);
        }
    }

    @FunctionalInterface
    public interface Converter extends CheckedFunction<ImplicitGeometry, org.citydb.model.geometry.ImplicitGeometry, ModelBuildException> {
    }
}
