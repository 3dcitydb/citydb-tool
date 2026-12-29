/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader.preprocess;

import org.citydb.io.citygml.reader.util.FeatureHelper;
import org.citygml4j.core.model.appearance.*;
import org.citygml4j.core.model.core.AbstractAppearanceProperty;
import org.citygml4j.core.model.core.AbstractCityObject;
import org.citygml4j.core.model.core.ImplicitGeometry;
import org.citygml4j.core.model.deprecated.appearance.DeprecatedPropertiesOfParameterizedTexture;
import org.citygml4j.core.model.deprecated.appearance.TextureAssociationReference;
import org.citygml4j.core.util.reference.DefaultReferenceResolver;
import org.citygml4j.core.visitor.ObjectWalker;
import org.citygml4j.core.visitor.VisitableObject;
import org.xmlobjects.copy.Copier;
import org.xmlobjects.copy.CopySession;
import org.xmlobjects.gml.model.base.AbstractGML;
import org.xmlobjects.gml.model.base.AbstractInlineOrByReferenceProperty;
import org.xmlobjects.gml.model.geometry.AbstractGeometry;
import org.xmlobjects.gml.model.geometry.GeometryProperty;
import org.xmlobjects.model.Child;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class GlobalAppearanceConverter {
    private final Copier copier;
    private final Map<String, List<AbstractSurfaceData>> targets = new ConcurrentHashMap<>();
    private final Map<String, Map<String, List<TextureAssociationProperty>>> textureAssociations = new ConcurrentHashMap<>();

    private Mode mode = Mode.TOPLEVEL;
    private boolean removeTargets;

    public enum Mode {
        TOPLEVEL,
        CHILD;

        @Override
        public String toString() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    GlobalAppearanceConverter(Copier copier) {
        this.copier = copier;
    }

    GlobalAppearanceConverter setMode(Mode mode) {
        this.mode = mode;
        return this;
    }

    GlobalAppearanceConverter removeTargets(boolean removeTargets) {
        this.removeTargets = removeTargets;
        return this;
    }

    boolean hasResolvableTargets() {
        return !targets.isEmpty();
    }

    void preprocess(List<Appearance> appearances) {
        if (!appearances.isEmpty()) {
            List<AbstractSurfaceData> processed = new ArrayList<>();
            ObjectWalker preprocessor = new ObjectWalker() {

                @Override
                public void visit(AbstractInlineOrByReferenceProperty<?> property) {
                    if (property.isSetReferencedObject()) {
                        Child child = copier.shallowCopy(property.getObject());
                        if (child instanceof AbstractGML object) {
                            object.setId(FeatureHelper.createId());
                        }

                        property.setInlineObjectIfValid(child);
                        property.setHref(null);
                    }

                    super.visit(property);
                }

                @Override
                public void visit(ParameterizedTexture texture) {
                    if (texture.hasDeprecatedProperties()) {
                        DeprecatedPropertiesOfParameterizedTexture properties = texture.getDeprecatedProperties();
                        Iterator<TextureAssociationReference> iterator = properties.getTargets().iterator();
                        while (iterator.hasNext()) {
                            TextureAssociationReference reference = iterator.next();
                            if (reference.isSetReferencedObject()) {
                                TextureAssociation copy = copier.shallowCopy(reference.getReferencedObject());
                                texture.getTextureParameterizations().add(new TextureAssociationProperty(copy));
                                iterator.remove();
                            } else if (reference.getURI() != null) {
                                targets.computeIfAbsent(
                                        FeatureHelper.getIdFromReference(reference.getURI()),
                                        v -> new ArrayList<>()).add(texture);
                            }
                        }
                    }

                    String textureId = FeatureHelper.getOrCreateId(texture);
                    for (TextureAssociationProperty property : texture.getTextureParameterizations()) {
                        GeometryReference reference = getGeometryReference(property);
                        if (reference != null && reference.getHref() != null) {
                            String geometryId = FeatureHelper.getIdFromReference(reference.getHref());
                            List<TextureAssociationProperty> associations = textureAssociations
                                    .computeIfAbsent(textureId, v -> new ConcurrentHashMap<>())
                                    .computeIfAbsent(geometryId, v -> new ArrayList<>(1));
                            if (associations.isEmpty()) {
                                targets.computeIfAbsent(geometryId, v -> new ArrayList<>()).add(texture);
                            }

                            associations.add(property);
                        }
                    }

                    processed.add(texture);
                }

                @Override
                public void visit(GeoreferencedTexture texture) {
                    addTargets(texture, texture.getTargets());
                    processed.add(texture);
                }

                @Override
                public void visit(X3DMaterial material) {
                    addTargets(material, material.getTargets());
                    processed.add(material);
                }

                private void addTargets(AbstractSurfaceData surfaceData, List<GeometryReference> references) {
                    for (GeometryReference reference : references) {
                        if (reference.getHref() != null) {
                            targets.computeIfAbsent(
                                    FeatureHelper.getIdFromReference(reference.getHref()),
                                    v -> new ArrayList<>()).add(surfaceData);
                        }
                    }
                }
            };

            DefaultReferenceResolver.newInstance().resolveReferences(appearances);
            appearances.forEach(appearance -> {
                appearance.accept(preprocessor);
                appearance.setSurfaceData(null);
            });

            // Copies made for links need the targets of the original, so they are removed last.
            processed.forEach(this::removeTargets);
        }
    }

    private void removeTargets(AbstractSurfaceData surfaceData) {
        switch (surfaceData) {
            case ParameterizedTexture texture -> texture.setTextureParameterizations(null);
            case GeoreferencedTexture texture -> texture.setTargets(null);
            case X3DMaterial material -> material.setTargets(null);
            default -> {
            }
        }
    }

    void convertGlobalAppearance(VisitableObject object) {
        process(object, removeTargets);
    }

    void convertAndRemoveGlobalAppearance(VisitableObject object) {
        process(object, true);
    }

    private void process(VisitableObject object, boolean removeTargets) {
        if (!targets.isEmpty()) {
            object.accept(new AppearanceProcessor(object, removeTargets));
        }
    }

    private GeometryReference getGeometryReference(TextureAssociationProperty property) {
        return property.getObject() != null && property.getObject().getTarget() != null
                ? property.getObject().getTarget()
                : null;
    }

    private class AppearanceProcessor extends ObjectWalker {
        private final Map<AbstractGML, CopySession> sessions = new IdentityHashMap<>();
        private final boolean removeTargets;
        private final AbstractCityObject topLevelFeature;

        AppearanceProcessor(VisitableObject object, boolean removeTargets) {
            this.removeTargets = removeTargets;
            topLevelFeature = object instanceof AbstractCityObject cityObject
                    ? cityObject
                    : object.getParent(AbstractCityObject.class);
        }

        @Override
        public void visit(AbstractGeometry geometry) {
            if (geometry.getId() != null) {
                List<AbstractSurfaceData> sources = removeTargets
                        ? targets.remove(geometry.getId())
                        : targets.get(geometry.getId());
                if (sources != null) {
                    for (AbstractSurfaceData source : sources) {
                        AbstractGML target = getTargetObject(geometry);
                        if (target != null) {
                            convertAppearance(target, source, geometry);
                        }
                    }
                }
            }
        }

        @Override
        public void visit(GeometryProperty<?> property) {
            if (property.isSetInlineObject()) {
                super.visit(property);
            }
        }

        private AbstractGML getTargetObject(AbstractGeometry geometry) {
            ImplicitGeometry implicitGeometry = geometry.getParent(ImplicitGeometry.class);
            if (implicitGeometry != null) {
                return implicitGeometry;
            } else if (mode == Mode.TOPLEVEL && topLevelFeature != null) {
                return topLevelFeature;
            } else {
                return geometry.getParent(AbstractCityObject.class);
            }
        }

        private void convertAppearance(AbstractGML target, AbstractSurfaceData source, AbstractGeometry geometry) {
            Appearance appearance = source.getParent(Appearance.class);
            AbstractSurfaceData surfaceData = getOrCreateSurfaceData(target, appearance, source);
            if (surfaceData instanceof ParameterizedTexture targetTexture) {
                Map<String, List<TextureAssociationProperty>> associations = textureAssociations.get(source.getId());
                if (associations != null) {
                    List<TextureAssociationProperty> properties = removeTargets
                            ? associations.remove(geometry.getId())
                            : associations.get(geometry.getId());
                    if (properties != null) {
                        for (TextureAssociationProperty property : properties) {
                            TextureAssociation association = copier.shallowCopy(property.getObject());
                            association.setTarget(new GeometryReference("#" + geometry.getId()));
                            targetTexture.getTextureParameterizations().add(new TextureAssociationProperty(association));
                        }

                        if (removeTargets && associations.isEmpty()) {
                            textureAssociations.remove(source.getId());
                        }
                    }
                }
            } else if (surfaceData instanceof X3DMaterial material) {
                material.getTargets().add(new GeometryReference("#" + geometry.getId()));
            } else if (surfaceData instanceof GeoreferencedTexture texture) {
                texture.getTargets().add(new GeometryReference("#" + geometry.getId()));
            }
        }

        private CopySession getSession(AbstractGML target) {
            return sessions.computeIfAbsent(target, v -> copier.createSession());
        }

        private Appearance getOrCreateAppearance(AbstractGML target, Appearance globalAppearance) {
            CopySession session = getSession(target);
            Appearance appearance = session.lookupClone(globalAppearance, Appearance.class);
            if (appearance != null) {
                return appearance;
            }

            List<AbstractAppearanceProperty> appearances = target instanceof AbstractCityObject cityObject
                    ? cityObject.getAppearances()
                    : ((ImplicitGeometry) target).getAppearances();

            appearance = copier.shallowCopy(globalAppearance, session);
            appearance.setId(target instanceof ImplicitGeometry ? FeatureHelper.createId() : null);
            appearances.add(new AbstractAppearanceProperty(appearance));

            return appearance;
        }

        private AbstractSurfaceData getOrCreateSurfaceData(AbstractGML target, Appearance globalAppearance, AbstractSurfaceData globalSurfaceData) {
            CopySession session = getSession(target);
            AbstractSurfaceData surfaceData = session.lookupClone(globalSurfaceData, AbstractSurfaceData.class);
            if (surfaceData != null) {
                return surfaceData;
            }

            surfaceData = copier.shallowCopy(globalSurfaceData, session);
            surfaceData.setId(null);
            Appearance appearance = getOrCreateAppearance(target, globalAppearance);
            appearance.getSurfaceData().add(new AbstractSurfaceDataProperty(surfaceData));

            return surfaceData;
        }
    }
}
