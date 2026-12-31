/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader.preprocess;

import org.citydb.core.cache.PersistentMapStore;
import org.citydb.core.concurrent.CountLatch;
import org.citydb.core.concurrent.ExecutorHelper;
import org.citydb.core.file.InputFile;
import org.citydb.io.citygml.reader.CityGMLReaderFactory;
import org.citydb.io.citygml.reader.options.LodOptions;
import org.citydb.io.reader.ReadException;
import org.citydb.io.reader.options.ImplicitGeometryScope;
import org.citygml4j.core.model.appearance.Appearance;
import org.citygml4j.core.model.cityobjectgroup.CityObjectGroup;
import org.citygml4j.core.model.core.AbstractFeature;
import org.citygml4j.core.model.core.ImplicitGeometry;
import org.citygml4j.core.util.reference.DefaultReferenceResolver;
import org.citygml4j.xml.module.citygml.CityGMLModules;
import org.citygml4j.xml.reader.CityGMLChunk;
import org.citygml4j.xml.reader.CityGMLInputFactory;
import org.citygml4j.xml.reader.CityGMLReader;
import org.xmlobjects.copy.Copier;
import org.xmlobjects.copy.CopierBuilder;
import org.xmlobjects.gml.util.reference.ReferenceResolver;

import javax.xml.namespace.QName;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;

public class CityGMLPreprocessor {
    private static final String FEATURE_ID = "featureId";
    private final PersistentMapStore store;
    private final GlobalAppearanceConverter appearanceConverter;
    private final ImplicitGeometryResolver implicitGeometryResolver;
    private final GeometryReferenceResolver globalReferenceResolver;
    private final DeprecatedPropertiesProcessor propertiesProcessor;
    private final CrossLodReferenceResolver crossLodResolver;
    private final ConcurrentLinkedQueue<CityObjectGroup> cityObjectGroups = new ConcurrentLinkedQueue<>();
    private final ReferenceResolver referenceResolver = DefaultReferenceResolver.newInstance();

    private LodFilter lodFilter;
    private boolean resolveCrossLodReferences = true;
    private int numberOfThreads;
    private Throwable exception;
    private volatile boolean shouldRun = true;

    public CityGMLPreprocessor(PersistentMapStore store) {
        this.store = store;
        Copier copier = CopierBuilder.newCopier();
        appearanceConverter = new GlobalAppearanceConverter(copier);
        implicitGeometryResolver = new ImplicitGeometryResolver();
        globalReferenceResolver = new GeometryReferenceResolver();
        propertiesProcessor = new DeprecatedPropertiesProcessor(copier);
        crossLodResolver = new CrossLodReferenceResolver()
                .setMode(CrossLodReferenceResolver.Mode.REMOVE_LOD4_REFERENCES);
    }

    public CityGMLPreprocessor useLod4AsLod3(boolean useLod4AsLod3) {
        propertiesProcessor.useLod4AsLod3(useLod4AsLod3);
        return this;
    }

    public CityGMLPreprocessor mapLod0RoofEdge(boolean mapLod0RoofEdge) {
        propertiesProcessor.mapLod0RoofEdge(mapLod0RoofEdge);
        return this;
    }

    public CityGMLPreprocessor mapLod1MultiSurfaces(boolean mapLod1MultiSurfaces) {
        propertiesProcessor.mapLod1MultiSurfaces(mapLod1MultiSurfaces);
        return this;
    }

    public CityGMLPreprocessor createCityObjectRelations(boolean createCityObjectRelations) {
        globalReferenceResolver.createCityObjectRelations(createCityObjectRelations);
        return this;
    }

    public CityGMLPreprocessor resolveCrossLodReferences(boolean resolveCrossLodReferences) {
        this.resolveCrossLodReferences = resolveCrossLodReferences;
        crossLodResolver.setMode(resolveCrossLodReferences
                ? CrossLodReferenceResolver.Mode.RESOLVE
                : CrossLodReferenceResolver.Mode.REMOVE_LOD4_REFERENCES);
        return this;
    }

    public CityGMLPreprocessor setLodOptions(LodOptions lodOptions) {
        lodFilter = LodFilter.of(lodOptions);
        return this;
    }

    public CityGMLPreprocessor setGlobalAppearanceMode(GlobalAppearanceConverter.Mode mode) {
        appearanceConverter.setMode(mode);
        return this;
    }

    public CityGMLPreprocessor setImplicitGeometryScope(ImplicitGeometryScope scope) {
        implicitGeometryResolver.withScope(scope);
        return this;
    }

    public CityGMLPreprocessor setNumberOfThreads(int numberOfThreads) {
        this.numberOfThreads = numberOfThreads;
        return this;
    }

    public CityGMLPreprocessor retainState(boolean retainState) {
        implicitGeometryResolver.retainState(retainState);
        appearanceConverter.removeTargets(!retainState);
        return this;
    }

    public ImplicitGeometryResolver getImplicitGeometryResolver() {
        return implicitGeometryResolver;
    }

    public Collection<CityObjectGroup> getCityObjectGroups() {
        return cityObjectGroups;
    }

    public void processGlobalObjects(InputFile file, CityGMLReaderFactory factory) throws ReadException {
        CityGMLInputFactory inputFactory = factory.createInputFactory();
        ExecutorService service = ExecutorHelper.newFixedAndBlockingThreadPool(numberOfThreads > 0
                ? numberOfThreads
                : Math.max(2, Runtime.getRuntime().availableProcessors()));
        CountLatch countLatch = new CountLatch();

        try {
            try (CityGMLReader reader = factory.createReader(file, inputFactory)) {
                List<Appearance> appearances = Collections.synchronizedList(new ArrayList<>());
                int featureId = 0;
                int globalId = 0;

                while (shouldRun && reader.hasNext()) {
                    CityGMLChunk chunk = reader.nextChunk();

                    QName name = chunk.getFirstElement();
                    if ((!"Appearance".equals(name.getLocalPart())
                            && !"CityObjectGroup".equals(name.getLocalPart()))
                            || !CityGMLModules.isCityGMLNamespace(name.getNamespaceURI())) {
                        chunk.getLocalProperties().set(FEATURE_ID, featureId++);
                    } else {
                        // not counted when the features are read again
                        chunk.getLocalProperties().set(FEATURE_ID, --globalId);
                    }

                    countLatch.increment();
                    service.execute(() -> {
                        try {
                            AbstractFeature feature = chunk.build();
                            if (feature instanceof Appearance appearance) {
                                appearances.add(appearance);
                            } else {
                                int id = (int) chunk.getLocalProperties().get(FEATURE_ID);
                                implicitGeometryResolver.collectImplicitGeometries(feature);
                                globalReferenceResolver.processGeometryReferences(feature, id);
                                if (feature instanceof CityObjectGroup group) {
                                    group.getLocalProperties().set(FEATURE_ID, id);
                                    cityObjectGroups.add(group);
                                }
                            }
                        } catch (Throwable e) {
                            shouldRun = false;
                            exception = e;
                        } finally {
                            countLatch.decrement();
                        }
                    });
                }

                countLatch.await();

                if (shouldRun && !appearances.isEmpty()) {
                    appearanceConverter.preprocess(appearances);
                }

                if (shouldRun && !cityObjectGroups.isEmpty()) {
                    CityObjectGroupRemover groupRemover = new CityObjectGroupRemover(cityObjectGroups, store);
                    propertiesProcessor.withCityObjectGroupRemover(groupRemover);
                    if (lodFilter != null) {
                        lodFilter.withCityObjectGroupRemover(groupRemover);
                    }
                }
            }

            if (shouldRun && implicitGeometryResolver.hasImplicitGeometries()) {
                for (ImplicitGeometry implicitGeometry : implicitGeometryResolver.getImplicitGeometries()) {
                    countLatch.increment();
                    service.execute(() -> {
                        try {
                            appearanceConverter.convertAndRemoveGlobalAppearance(implicitGeometry);
                            referenceResolver.resolveReferences(implicitGeometry);
                        } finally {
                            countLatch.decrement();
                        }
                    });
                }

                countLatch.await();
            }

            if (shouldRun && globalReferenceResolver.hasReferences()) {
                try (CityGMLReader reader = factory.createReader(file, inputFactory,
                        "CityObjectGroup", "Appearance")) {
                    while (shouldRun && reader.hasNext()) {
                        CityGMLChunk chunk = reader.nextChunk();

                        countLatch.increment();
                        service.execute(() -> {
                            try {
                                globalReferenceResolver.processReferencedGeometries(chunk.build());
                            } catch (Exception e) {
                                shouldRun = false;
                                exception = e;
                            } finally {
                                countLatch.decrement();
                            }
                        });
                    }

                    countLatch.await();
                }
            }

            for (CityObjectGroup group : cityObjectGroups) {
                if (shouldRun) {
                    preprocess(group, (int) group.getLocalProperties().get(FEATURE_ID));
                }
            }

            if (exception != null) {
                throw exception;
            }
        } catch (Throwable e) {
            throw new ReadException("Failed to read global objects.", e);
        } finally {
            service.shutdown();
        }
    }

    public boolean process(AbstractFeature feature, int featureId) {
        return shouldRun
                && preprocess(feature, featureId)
                && (lodFilter == null || lodFilter.filter(feature));
    }

    private boolean preprocess(AbstractFeature feature, int featureId) {
        implicitGeometryResolver.removeTemplateGeometries(feature);
        appearanceConverter.convertGlobalAppearance(feature);
        referenceResolver.resolveReferences(feature);
        globalReferenceResolver.resolveGeometryReferences(feature, featureId);
        if (resolveCrossLodReferences || !propertiesProcessor.isUseLod4AsLod3()) {
            crossLodResolver.resolveCrossLodReferences(feature);
        }

        return propertiesProcessor.process(feature);
    }

    public void postprocess() {
        if (shouldRun) {
            propertiesProcessor.postprocess();
            if (lodFilter != null) {
                lodFilter.postprocess();
            }
        }
    }

    public void cancel() {
        shouldRun = false;
    }
}
