/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.query;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.citydb.config.SerializableConfig;
import org.citydb.config.common.CountLimit;
import org.citydb.config.common.SrsReference;
import org.citydb.database.schema.FeatureType;
import org.citydb.model.common.Name;
import org.citydb.model.common.PrefixedName;
import org.citydb.model.encoding.PrefixedNamesReader;
import org.citydb.model.encoding.PrefixedNamesWriter;
import org.citydb.model.feature.FeatureTypeProvider;
import org.citydb.model.feature.Validity;
import org.citydb.query.filter.Filter;
import org.citydb.query.filter.encoding.FilterConfigReader;
import org.citydb.query.filter.encoding.FilterConfigWriter;
import org.citydb.query.lod.LodFilter;
import org.citydb.query.sorting.Sorting;
import org.citydb.query.temptable.TempTableFilter;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.annotation.JsonSerialize;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@SerializableConfig(name = "query")
public class Query {
    @JsonSerialize(using = PrefixedNamesWriter.class)
    @JsonDeserialize(using = PrefixedNamesReader.class)
    private List<PrefixedName> featureTypes;
    @JsonSerialize(using = FilterConfigWriter.class)
    @JsonDeserialize(using = FilterConfigReader.class)
    private Filter filter;
    private SrsReference filterSrs;
    private Validity validity;
    private LodFilter lodFilter;
    private Sorting sorting;
    private CountLimit countLimit;
    @JsonIgnore
    private List<TempTableFilter> tempTableFilters;

    public static Query newInstance() {
        return new Query();
    }

    public static Query of(Query other) {
        return Query.newInstance()
                .setFeatureTypes(other.featureTypes != null ? new ArrayList<>(other.featureTypes) : null)
                .setFilter(other.filter)
                .setFilterSrs(other.filterSrs)
                .setValidity(other.validity)
                .setLodFilter(other.lodFilter)
                .setSorting(other.sorting)
                .setCountLimit(other.countLimit)
                .setTempTableFilters(other.tempTableFilters != null ? new ArrayList<>(other.tempTableFilters) : null);
    }

    public boolean hasFeatureTypes() {
        return featureTypes != null && !featureTypes.isEmpty();
    }

    public List<PrefixedName> getFeatureTypes() {
        if (featureTypes == null) {
            featureTypes = new ArrayList<>();
        }

        return featureTypes;
    }

    public Query setFeatureTypes(List<PrefixedName> featureTypes) {
        this.featureTypes = featureTypes;
        return this;
    }

    public Query addFeatureType(PrefixedName featureType) {
        if (featureType != null) {
            getFeatureTypes().add(featureType);
        }

        return this;
    }

    public Query addFeatureType(String name, String namespace) {
        return addFeatureType(PrefixedName.of(name, namespace));
    }

    public Query addFeatureType(String name) {
        return addFeatureType(PrefixedName.of(name));
    }

    public Query addFeatureType(Name name) {
        return addFeatureType(name.getLocalName(), name.getNamespace());
    }

    public Query addFeatureType(FeatureTypeProvider provider) {
        return addFeatureType(provider.getName());
    }

    public Query addFeatureType(FeatureType featureType) {
        return addFeatureType(featureType.getName());
    }

    public Optional<Filter> getFilter() {
        return Optional.ofNullable(filter);
    }

    public Query setFilter(Filter filter) {
        this.filter = filter;
        return this;
    }

    public Optional<SrsReference> getFilterSrs() {
        return Optional.ofNullable(filterSrs);
    }

    public Query setFilterSrs(SrsReference filterSrs) {
        this.filterSrs = filterSrs;
        return this;
    }

    public Validity getValidity() {
        return validity != null ? validity : Validity.valid();
    }

    public Query setValidity(Validity validity) {
        this.validity = validity;
        return this;
    }

    public Optional<LodFilter> getLodFilter() {
        return Optional.ofNullable(lodFilter);
    }

    public Query setLodFilter(LodFilter lodFilter) {
        this.lodFilter = lodFilter;
        return this;
    }

    public Optional<Sorting> getSorting() {
        return Optional.ofNullable(sorting);
    }

    public Query setSorting(Sorting sorting) {
        this.sorting = sorting;
        return this;
    }

    public Optional<CountLimit> getCountLimit() {
        return Optional.ofNullable(countLimit);
    }

    public Query setCountLimit(CountLimit countLimit) {
        this.countLimit = countLimit;
        return this;
    }

    public boolean hasTempTableFilters() {
        return tempTableFilters != null && !tempTableFilters.isEmpty();
    }

    public List<TempTableFilter> getTempTableFilters() {
        if (tempTableFilters == null) {
            tempTableFilters = new ArrayList<>();
        }

        return tempTableFilters;
    }

    public Query setTempTableFilters(List<TempTableFilter> tempTableFilters) {
        this.tempTableFilters = tempTableFilters;
        return this;
    }

    public Query addTempTableFilter(TempTableFilter tempTableFilter) {
        if (tempTableFilter != null) {
            getTempTableFilters().add(tempTableFilter);
        }

        return this;
    }
}
