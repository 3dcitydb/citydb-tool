/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.writer;

import org.citydb.config.ConfigException;
import org.citydb.core.cache.PersistentMapStore;
import org.citydb.core.concurrent.CountLatch;
import org.citydb.core.concurrent.ExecutorHelper;
import org.citydb.core.file.OutputFile;
import org.citydb.io.citygml.CityGMLAdapterContext;
import org.citydb.io.citygml.writer.util.GlobalFeatureWriter;
import org.citydb.io.writer.FeatureWriter;
import org.citydb.io.writer.WriteException;
import org.citydb.io.writer.WriteOptions;
import org.citydb.model.feature.Feature;
import org.citydb.model.geometry.Coordinate;
import org.citydb.model.geometry.ImplicitGeometry;
import org.citygml4j.cityjson.CityJSONContext;
import org.citygml4j.cityjson.CityJSONContextException;
import org.citygml4j.cityjson.model.metadata.Metadata;
import org.citygml4j.cityjson.model.metadata.ReferenceSystem;
import org.citygml4j.cityjson.writer.AbstractCityJSONWriter;
import org.citygml4j.core.model.appearance.Appearance;
import org.citygml4j.core.model.core.AbstractAppearanceProperty;
import org.citygml4j.core.model.core.AbstractFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xmlobjects.gml.model.geometry.AbstractGeometry;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

public class CityJSONWriter implements FeatureWriter, GlobalFeatureWriter {
    private final Logger logger = LoggerFactory.getLogger(CityJSONWriter.class);
    private final AbstractCityJSONWriter<?> writer;
    private final PersistentMapStore store;
    private final ExecutorService service;
    private final ThreadLocal<ModelSerializerHelper> helpers;
    private final CountLatch countLatch;

    private volatile boolean shouldRun = true;
    private Throwable exception;

    public CityJSONWriter(OutputFile file, WriteOptions options, CityGMLAdapterContext context) throws WriteException {
        Objects.requireNonNull(file, "The output file must not be null.");
        Objects.requireNonNull(options, "The write options must not be null.");
        Objects.requireNonNull(context, "The CityGML adapter context must not be null.");

        CityJSONContext cityJSONContext;
        try {
            cityJSONContext = CityJSONContext.newInstance(context.getClass().getClassLoader());
        } catch (CityJSONContextException e) {
            throw new WriteException("Failed to create CityJSON context.", e);
        }

        CityJSONFormatOptions formatOptions;
        try {
            formatOptions = options.getFormatOptions()
                    .getOrElse(CityJSONFormatOptions.class, CityJSONFormatOptions::new);
        } catch (ConfigException e) {
            throw new WriteException("Failed to get CityJSON format options from config.", e);
        }

        writer = CityJSONWriterFactory.newInstance(cityJSONContext, options, formatOptions)
                .createWriter(file);
        writer.getMetadata().setReferenceSystem(ReferenceSystem.parse(options.getSrsName().orElse(null)));

        try {
            store = PersistentMapStore.builder()
                    .tempDirectory(options.getTempDirectory().orElse(null))
                    .build();
            logger.debug("Initialized CityJSON writer cache at {}.", store.getBackingFile());
        } catch (IOException e) {
            throw new WriteException("Failed to initialize local cache.", e);
        }

        service = ExecutorHelper.newFixedAndBlockingThreadPool(1, 100);
        helpers = ThreadLocal.withInitial(() -> new ModelSerializerHelper(this, store, context)
                .initialize(options, formatOptions));
        countLatch = new CountLatch();

        processGlobalTemplates(formatOptions.consumeGlobalTemplates());
    }

    @Override
    public CompletableFuture<Boolean> write(Feature feature) throws WriteException {
        if (shouldRun) {
            try {
                AbstractFeature converted = helpers.get().getTopLevelFeature(feature);
                return writeCityObject(converted);
            } catch (Throwable e) {
                shouldRun = false;
                throw new WriteException("Failed to write feature.", e);
            }
        } else {
            return new CompletableFuture<>();
        }
    }

    @Override
    public void write(AbstractFeature feature) throws WriteException {
        writeCityObject(feature);
    }

    private CompletableFuture<Boolean> writeCityObject(AbstractFeature feature) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        if (shouldRun) {
            countLatch.increment();
            service.execute(() -> {
                try {
                    if (feature != null) {
                        writer.writeCityObject(feature);
                        result.complete(true);
                    } else {
                        result.complete(false);
                    }
                } catch (Throwable e) {
                    shouldRun = false;
                    result.completeExceptionally(new WriteException("Failed to write feature.", e));
                } finally {
                    countLatch.decrement();
                }
            });
        } else {
            result.cancel(true);
        }

        return result;
    }

    private void processGlobalTemplates(List<ImplicitGeometry> globalTemplates) throws WriteException {
        if (!globalTemplates.isEmpty()) {
            Map<AbstractGeometry, Number> geometries = Collections.synchronizedMap(new IdentityHashMap<>());
            List<Appearance> appearances = Collections.synchronizedList(new ArrayList<>());

            for (Iterator<ImplicitGeometry> iterator = globalTemplates.iterator(); shouldRun && iterator.hasNext(); ) {
                ImplicitGeometry template = iterator.next();
                iterator.remove();

                countLatch.increment();
                service.execute(() -> {
                    try {
                        org.citygml4j.core.model.core.ImplicitGeometry implicitGeometry = helpers.get()
                                .getImplicitGeometry(template);
                        if (implicitGeometry != null) {
                            if (implicitGeometry.getRelativeGeometry() != null
                                    && implicitGeometry.getRelativeGeometry().isSetInlineObject()) {
                                geometries.put(implicitGeometry.getRelativeGeometry().getObject(),
                                        template.getUserProperties().getOrDefault(
                                                CityJSONFormatOptions.TEMPLATE_LOD_PROPERTY, Number.class, () -> 0));
                            }

                            if (implicitGeometry.isSetAppearances()) {
                                implicitGeometry.getAppearances().stream()
                                        .map(AbstractAppearanceProperty::getObject)
                                        .filter(Appearance.class::isInstance)
                                        .map(Appearance.class::cast)
                                        .forEach(appearances::add);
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
            if (exception == null) {
                geometries.forEach(writer::withGlobalTemplateGeometry);
                appearances.forEach(writer::withGlobalAppearance);
            } else {
                throw new WriteException("Failed to preprocess global template geometries.", exception);
            }
        }
    }

    @Override
    public void writeMetadata(org.citydb.io.writer.metadata.Metadata metadata) {
        if (metadata == null) {
            return;
        }

        Metadata target = writer.getMetadata();
        metadata.getTitle().ifPresent(target::setTitle);

        metadata.getExtent().ifPresent(extent -> {
            Coordinate lowerCorner = extent.getLowerCorner();
            Coordinate upperCorner = extent.getUpperCorner();
            target.setGeographicalExtent(List.of(
                    lowerCorner.getX(), lowerCorner.getY(), lowerCorner.getZ(),
                    upperCorner.getX(), upperCorner.getY(), upperCorner.getZ()
            ));
        });

        writer.withMetadata(target);
    }

    @Override
    public void cancel() {
        shouldRun = false;
    }

    @Override
    public void close() throws WriteException {
        try {
            countLatch.await();
            store.close();
            writer.close();
        } catch (Exception e) {
            throw new WriteException("Failed to close CityJSON writer.", e);
        } finally {
            service.shutdown();
        }
    }
}
