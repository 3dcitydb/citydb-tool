/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader.preprocess;

import org.citydb.core.cache.PersistentMapStore;
import org.citydb.io.citygml.reader.options.LodOptions;
import org.citydb.io.reader.options.ImplicitGeometryScope;
import org.citygml4j.core.model.cityobjectgroup.CityObjectGroup;
import org.citygml4j.core.model.core.AbstractFeature;
import org.citygml4j.core.util.reference.DefaultReferenceResolver;
import org.xmlobjects.gml.util.reference.ReferenceResolver;

import java.util.Collection;
import java.util.concurrent.ConcurrentLinkedQueue;

public class CityJSONPreprocessor {
    private final ImplicitGeometryResolver implicitGeometryResolver;
    private final ReferenceResolver referenceResolver = DefaultReferenceResolver.newInstance();
    private final ConcurrentLinkedQueue<CityObjectGroup> cityObjectGroups = new ConcurrentLinkedQueue<>();
    private final CityObjectGroupRemover groupRemover;
    private LodFilter lodFilter;

    public CityJSONPreprocessor(PersistentMapStore store) {
        implicitGeometryResolver = new ImplicitGeometryResolver();
        groupRemover = new CityObjectGroupRemover(cityObjectGroups, store);
    }

    public ImplicitGeometryResolver getImplicitGeometryResolver() {
        return implicitGeometryResolver;
    }

    public CityJSONPreprocessor setImplicitGeometryScope(ImplicitGeometryScope scope) {
        implicitGeometryResolver.withScope(scope);
        return this;
    }

    public CityJSONPreprocessor setLodOptions(LodOptions lodOptions) {
        lodFilter = LodFilter.of(lodOptions);
        if (lodFilter != null) {
            lodFilter.withCityObjectGroupRemover(groupRemover);
        }

        return this;
    }

    public CityJSONPreprocessor retainState(boolean retainState) {
        implicitGeometryResolver.retainState(retainState);
        return this;
    }

    public Collection<CityObjectGroup> getCityObjectGroups() {
        return cityObjectGroups;
    }

    public void processGlobalObjects(AbstractFeature feature) {
        implicitGeometryResolver.collectImplicitGeometries(feature);
    }

    public boolean process(AbstractFeature feature) {
        referenceResolver.resolveReferences(feature);
        implicitGeometryResolver.removeTemplateGeometries(feature);
        if (feature instanceof CityObjectGroup group) {
            cityObjectGroups.add(group);
            return false;
        }

        return lodFilter == null || lodFilter.filter(feature);
    }

    public void postprocess() {
        if (lodFilter != null) {
            lodFilter.postprocess();
        } else {
            groupRemover.postprocess();
        }
    }

    public void clear() {
        cityObjectGroups.clear();
    }
}
