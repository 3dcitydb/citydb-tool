/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader;

import org.citydb.config.ConfigException;
import org.citydb.core.cache.PersistentMapStore;
import org.citydb.core.concurrent.CountLatch;
import org.citydb.core.concurrent.ExecutorHelper;
import org.citydb.core.file.InputFile;
import org.citydb.io.citygml.CityGMLAdapterContext;
import org.citydb.io.citygml.reader.preprocess.CityGMLPreprocessor;
import org.citydb.io.citygml.reader.util.FileMetadata;
import org.citydb.io.citygml.reader.util.TemplateReferenceBuilder;
import org.citydb.io.reader.FeatureReader;
import org.citydb.io.reader.ReadException;
import org.citydb.io.reader.ReadOptions;
import org.citydb.io.reader.filter.Filter;
import org.citydb.model.feature.Feature;
import org.citygml4j.core.model.cityobjectgroup.CityObjectGroup;
import org.citygml4j.core.model.core.AbstractFeature;
import org.citygml4j.xml.CityGMLContext;
import org.citygml4j.xml.CityGMLContextException;
import org.citygml4j.xml.module.citygml.CoreModule;
import org.citygml4j.xml.reader.CityGMLChunk;
import org.citygml4j.xml.reader.CityGMLInputFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xmlobjects.XMLObjectsException;

import java.io.IOException;
import java.util.Iterator;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

public class CityGMLReader extends FeatureReader {
    private final Logger logger = LoggerFactory.getLogger(CityGMLReader.class);
    private final InputFile file;
    private final ReadOptions options;
    private final CityGMLAdapterContext context;
    private final CityGMLContext cityGMLContext;
    private final CityGMLReaderFactory factory;
    private final CityGMLFormatOptions formatOptions;
    private final PersistentMapStore store;
    private final Filter filter;

    private volatile boolean isPreprocessed;
    private volatile boolean shouldRun = true;
    private CityGMLPreprocessor preprocessor;
    private Throwable exception;

    public CityGMLReader(InputFile file, ReadOptions options, CityGMLAdapterContext context) throws ReadException {
        this.file = Objects.requireNonNull(file, "The input file must not be null.");
        this.options = Objects.requireNonNull(options, "The read options must not be null.");
        this.context = Objects.requireNonNull(context, "The CityGML adapter context must not be null.");

        try {
            cityGMLContext = CityGMLContext.newInstance(context.getClass().getClassLoader());
        } catch (CityGMLContextException e) {
            throw new ReadException("Failed to create CityGML context.", e);
        }

        try {
            formatOptions = options.getFormatOptions()
                    .getOrElse(CityGMLFormatOptions.class, CityGMLFormatOptions::new);
        } catch (ConfigException e) {
            throw new ReadException("Failed to get CityGML format options from config.", e);
        }

        try {
            store = PersistentMapStore.builder()
                    .tempDirectory(options.getTempDirectory().orElse(null))
                    .build();
            logger.debug("Initialized CityGML reader cache at {}.", store.getBackingFile());
        } catch (IOException e) {
            throw new ReadException("Failed to initialize local cache.", e);
        }

        factory = CityGMLReaderFactory.newInstance(cityGMLContext, options, formatOptions);
        filter = options.getFilter().orElseGet(Filter::acceptAll);
        preprocessor = new CityGMLPreprocessor(store)
                .resolveCrossLodReferences(formatOptions.isResolveCrossLodReferences())
                .createCityObjectRelations(formatOptions.isCreateCityObjectRelations())
                .useLod4AsLod3(formatOptions.isUseLod4AsLod3())
                .mapLod0RoofEdge(formatOptions.isMapLod0RoofEdge())
                .mapLod1MultiSurfaces(formatOptions.isMapLod1MultiSurfaces())
                .setImplicitGeometryScope(options.getImplicitGeometryScope())
                .setLodOptions(formatOptions.getLodOptions().orElse(null))
                .setNumberOfThreads(options.getNumberOfThreads());
    }

    @Override
    protected void doPrepass(Consumer<Feature> consumer) throws ReadException {
        read(consumer, true);
    }

    @Override
    protected void doRead(Consumer<Feature> consumer) throws ReadException {
        read(consumer, false);
    }

    private void read(Consumer<Feature> consumer, boolean retainState) throws ReadException {
        shouldRun = true;
        preprocessor.retainState(retainState);
        if (!isPreprocessed) {
            preprocess();
            readTemplatesAsReference();
        }

        CityGMLInputFactory inputFactory = factory.createInputFactory();
        int threads = filter.needsSequentialProcessing() ? 1 : options.getNumberOfThreads() > 0
                ? options.getNumberOfThreads()
                : Math.max(2, Runtime.getRuntime().availableProcessors());
        ExecutorService service = ExecutorHelper.newFixedAndBlockingThreadPool(threads);
        CountLatch countLatch = new CountLatch();

        try (org.citygml4j.xml.reader.CityGMLReader reader = factory.createReader(file, inputFactory,
                "CityObjectGroup", "Appearance")) {
            int featureId = 0;
            FileMetadata metadata = FileMetadata.of(reader);
            ThreadLocal<ModelBuilderHelper> helpers = ThreadLocal.withInitial(() ->
                    new ModelBuilderHelper(file, preprocessor.getImplicitGeometryResolver(), store, context)
                            .initialize(metadata, options, formatOptions, cityGMLContext));

            while (shouldRun && reader.hasNext()) {
                CityGMLChunk chunk = reader.nextChunk();
                chunk.getLocalProperties().set("featureId", featureId++);

                countLatch.increment();
                service.execute(() -> {
                    try {
                        AbstractFeature feature = chunk.build();
                        if (!(feature instanceof CityObjectGroup)
                                && preprocessor.process(feature, (int) chunk.getLocalProperties().get("featureId"))) {
                            process(feature, consumer, helpers.get());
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
            preprocessor.postprocess();

            Iterator<CityObjectGroup> iterator = preprocessor.getCityObjectGroups().iterator();
            while (shouldRun && iterator.hasNext()) {
                CityObjectGroup group = iterator.next();
                countLatch.increment();
                service.execute(() -> {
                    try {
                        process(group, consumer, helpers.get());
                    } catch (Throwable e) {
                        shouldRun = false;
                        exception = e;
                    } finally {
                        countLatch.decrement();
                    }
                });
            }

            countLatch.await();
            if (exception != null) {
                throw exception;
            }
        } catch (Throwable e) {
            throw new ReadException("Failed to read input file.", e);
        } finally {
            service.shutdown();
            store.clear();
            exception = null;
        }
    }

    private void process(AbstractFeature feature, Consumer<Feature> consumer, ModelBuilderHelper helper) throws Exception {
        Feature object = helper.getTopLevelFeature(feature);
        if (object != null) {
            Filter.Result result = filter.test(object);
            if (result == Filter.Result.ACCEPT) {
                consumer.accept(object);
            } else if (result == Filter.Result.STOP) {
                shouldRun = false;
            }
        }
    }

    private void preprocess() throws ReadException {
        logger.debug("Reading global objects and resolving global references...");
        preprocessor.processGlobalObjects(file, factory);
        isPreprocessed = true;
        logger.debug("Finished processing global objects and references.");
    }

    private void readTemplatesAsReference() throws ReadException {
        try {
            TemplateReferenceBuilder builder = new TemplateReferenceBuilder();
            cityGMLContext.getXMLObjects()
                    .registerBuilder(builder, CoreModule.v3_0.getNamespaceURI(), "ImplicitGeometry")
                    .registerBuilder(builder, CoreModule.v2_0.getNamespaceURI(), "ImplicitGeometry")
                    .registerBuilder(builder, CoreModule.v1_0.getNamespaceURI(), "ImplicitGeometry");
        } catch (XMLObjectsException e) {
            throw new ReadException("Failed to register template reference builder.", e);
        }
    }

    @Override
    protected void doCancel() {
        shouldRun = false;
        preprocessor.cancel();
    }

    @Override
    protected void doClose() {
        store.close();
        preprocessor = null;
        exception = null;
    }
}
