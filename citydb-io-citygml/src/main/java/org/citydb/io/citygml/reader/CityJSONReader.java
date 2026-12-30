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
import org.citydb.io.citygml.reader.preprocess.CityJSONPreprocessor;
import org.citydb.io.citygml.reader.util.FileMetadata;
import org.citydb.io.reader.FeatureReader;
import org.citydb.io.reader.ReadException;
import org.citydb.io.reader.ReadOptions;
import org.citydb.io.reader.filter.Filter;
import org.citydb.model.feature.Feature;
import org.citygml4j.cityjson.CityJSONContext;
import org.citygml4j.cityjson.CityJSONContextException;
import org.citygml4j.core.model.cityobjectgroup.CityObjectGroup;
import org.citygml4j.core.model.core.AbstractFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Iterator;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

public class CityJSONReader extends FeatureReader {
    private final Logger logger = LoggerFactory.getLogger(CityJSONReader.class);
    private final InputFile file;
    private final ReadOptions options;
    private final CityGMLAdapterContext context;
    private final CityJSONReaderFactory factory;
    private final CityJSONFormatOptions formatOptions;
    private final PersistentMapStore store;
    private final Filter filter;
    private final CityJSONPreprocessor preprocessor;

    private volatile boolean shouldRun = true;
    private Throwable exception;

    public CityJSONReader(InputFile file, ReadOptions options, CityGMLAdapterContext context) throws ReadException {
        this.file = Objects.requireNonNull(file, "The input file must not be null.");
        this.options = Objects.requireNonNull(options, "The read options must not be null.");
        this.context = Objects.requireNonNull(context, "The CityGML adapter context must not be null.");

        CityJSONContext cityJSONContext;
        try {
            cityJSONContext = CityJSONContext.newInstance(context.getClass().getClassLoader());
        } catch (CityJSONContextException e) {
            throw new ReadException("Failed to create CityJSON context.", e);
        }

        try {
            formatOptions = options.getFormatOptions()
                    .getOrElse(CityJSONFormatOptions.class, CityJSONFormatOptions::new);
        } catch (ConfigException e) {
            throw new ReadException("Failed to get CityJSON format options from config.", e);
        }

        try {
            store = PersistentMapStore.builder()
                    .tempDirectory(options.getTempDirectory().orElse(null))
                    .build();
            logger.debug("Initialized CityJSON reader cache at {}.", store.getBackingFile());
        } catch (IOException e) {
            throw new ReadException("Failed to initialize local cache.", e);
        }

        factory = CityJSONReaderFactory.newInstance(cityJSONContext, options, formatOptions);
        filter = options.getFilter().orElseGet(Filter::acceptAll);
        preprocessor = new CityJSONPreprocessor(store)
                .setImplicitGeometryScope(options.getImplicitGeometryScope())
                .setLodOptions(formatOptions.getLodOptions().orElse(null));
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
        int threads = filter.needsSequentialProcessing() ? 1 : options.getNumberOfThreads() > 0
                ? options.getNumberOfThreads()
                : Math.max(2, Runtime.getRuntime().availableProcessors());
        ExecutorService service = ExecutorHelper.newFixedAndBlockingThreadPool(threads);
        CountLatch countLatch = new CountLatch();

        try (org.citygml4j.cityjson.reader.CityJSONReader reader = factory.createReader(file)) {
            FileMetadata metadata = FileMetadata.of(reader);
            ThreadLocal<ModelBuilderHelper> helpers = ThreadLocal.withInitial(() ->
                    new ModelBuilderHelper(file, preprocessor.getImplicitGeometryResolver(), store, context)
                            .initialize(metadata, options, formatOptions));

            while (shouldRun && reader.hasNext()) {
                AbstractFeature feature = reader.next();
                preprocessor.retainState(retainState)
                        .processGlobalObjects(feature);

                countLatch.increment();
                service.execute(() -> {
                    try {
                        if (preprocessor.process(feature)) {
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
            preprocessor.clear();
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

    @Override
    protected void doCancel() {
        shouldRun = false;
    }

    @Override
    protected void doClose() {
        store.close();
        exception = null;
    }
}
