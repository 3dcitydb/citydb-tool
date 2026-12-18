/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.exporter;

import org.citydb.core.concurrent.CountLatch;
import org.citydb.core.concurrent.ExecutorHelper;
import org.citydb.core.function.CheckedSupplier;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.model.feature.Feature;
import org.citydb.model.geometry.ImplicitGeometry;
import org.citydb.operation.exporter.util.ImplicitGeometryRegistry;
import org.citydb.operation.exporter.util.PropertyProjection;
import org.citydb.operation.util.RuleException;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

public class Exporter implements AutoCloseable {
    private ExecutorService service;
    private ImplicitGeometryRegistry implicitGeometryRegistry;
    private PropertyProjection propertyProjection;
    private ThreadLocal<ExportHelper> contexts;
    private Set<ExportHelper> helpers;
    private CountLatch countLatch;

    private volatile State state = State.SESSION_NOT_STARTED;
    private volatile boolean shouldRun;

    public enum State {
        SESSION_NOT_STARTED,
        SESSION_STARTED,
        SESSION_CLOSED
    }

    private Exporter() {
    }

    public static Exporter newInstance() {
        return new Exporter();
    }

    public State getState() {
        return state;
    }

    public boolean wasSuccessful() {
        return shouldRun;
    }

    public Exporter startSession(DatabaseAdapter adapter, ExportOptions options) throws ExportException {
        if (state == State.SESSION_STARTED) {
            return this;
        }

        Objects.requireNonNull(adapter, "The database adapter must not be null.");
        Objects.requireNonNull(options, "The export options must not be null.");

        try {
            propertyProjection = PropertyProjection.of(options.getPropertyOptions(),
                    adapter.getSchemaAdapter().getSchemaMapping());
        } catch (RuleException e) {
            throw new ExportException("Invalid property options.", e);
        }

        implicitGeometryRegistry = ImplicitGeometryRegistry.of(options.getImplicitGeometryScope());

        helpers = ConcurrentHashMap.newKeySet();
        service = ExecutorHelper.newFixedAndBlockingThreadPool(options.getNumberOfThreads() > 0
                ? options.getNumberOfThreads()
                : Math.max(2, Runtime.getRuntime().availableProcessors()), 1000);

        countLatch = new CountLatch();
        contexts = ThreadLocal.withInitial(() -> {
            try {
                ExportHelper helper = new ExportHelper(adapter, options, implicitGeometryRegistry, propertyProjection);
                helpers.add(helper);
                return helper;
            } catch (Exception e) {
                shouldRun = false;
                throw new RuntimeException("Failed to start export session.", e);
            }
        });

        state = State.SESSION_STARTED;
        shouldRun = true;
        return this;
    }

    public CompletableFuture<Feature> exportFeature(long id) {
        return exportFeature(id, 0);
    }

    public CompletableFuture<Feature> exportFeature(long id, long sequenceId) {
        return doExport(() -> contexts.get().exportFeature(id, sequenceId));
    }

    public CompletableFuture<ImplicitGeometry> exportImplicitGeometry(long id) {
        return doExport(() -> contexts.get().exportImplicitGeometry(id));
    }

    private <T> CompletableFuture<T> doExport(CheckedSupplier<T, Throwable> supplier) {
        CompletableFuture<T> result = new CompletableFuture<>();
        if (shouldRun) {
            if (state == State.SESSION_STARTED) {
                countLatch.increment();
                service.execute(() -> {
                    try {
                        result.complete(supplier.get());
                    } catch (Throwable e) {
                        shouldRun = false;
                        result.completeExceptionally(e);
                    } finally {
                        countLatch.decrement();
                    }
                });
            } else {
                result.completeExceptionally(new ExportException("Illegal to export data outside a session."));
            }
        } else {
            result.cancel(true);
        }

        return result;
    }

    public void closeSession() throws ExportException {
        if (state == State.SESSION_NOT_STARTED || state == State.SESSION_CLOSED) {
            return;
        }

        try {
            state = State.SESSION_CLOSED;
            countLatch.await();

            for (ExportHelper helper : helpers) {
                try {
                    helper.close();
                } catch (Exception e) {
                    //
                }
            }
        } catch (Exception e) {
            shouldRun = false;
            throw new ExportException("Failed to close export session.", e);
        } finally {
            service.shutdown();
            implicitGeometryRegistry.clear();
        }
    }

    @Override
    public void close() throws ExportException {
        closeSession();
    }
}
