/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.cli.visExporter.options;

import org.citydb.cli.common.Option;
import picocli.CommandLine;

import java.util.List;

public class AttributeOptions implements Option {
    @CommandLine.Option(names = "--attributes", split = ",", paramLabel = "<col=path>",
            description = "Declarative whitelist of columns to emit on the per-feature " +
                    "attribute table. Each comma-separated entry has the form " +
                    "'<output_col>=<path>', where <path> is a CQL2 property reference, " +
                    "written and resolved as in --filter: names with namespace alias " +
                    "('con:height'), dot-separated paths into complex attributes, " +
                    "sub-features and addresses ('con:height.con:status', " +
                    "'bldg:address.core:street', 'core:boundary.con:RoofSurface.core:objectId'), " +
                    "conditions in square brackets on any step " +
                    "('bldg:address[core:city = 'Berlin'].core:street'), a position " +
                    "('bldg:function[2]') and '::<type>' casts on generic attributes " +
                    "('gen:storeys::int'). A complex attribute with a value yields that value " +
                    "('con:height' is the height in 'con:height.con:value'); unit and code space " +
                    "are sub-properties ('con:height.con:value.core:uom', " +
                    "'core:name.core:codeSpace'). A generic attribute without a cast yields " +
                    "whatever value it stores. Only values that fit a table cell can be " +
                    "selected: booleans (written as 1 or 0), integers, doubles, strings, " +
                    "timestamps and arrays of them (written as text, joined by '; '). They may " +
                    "also come from an appearance and its surface data " +
                    "('core:appearance.app:theme', " +
                    "'core:appearance.app:surfaceData.app:X3DMaterial.app:diffuseColor'), from an " +
                    "implicit geometry or from the LoD of a geometry " +
                    "('core:lod2MultiSurface.core:lod'). Geometries are rejected. " +
                    "A path is resolved for each feature type " +
                    "separately; the column stays empty for feature types it does not apply to, " +
                    "and it is an error if it applies to none. Prefer names with a namespace " +
                    "alias: an unprefixed name that matches no property is silently taken as a " +
                    "generic attribute. If a path yields several values for a feature, all of " +
                    "them are written, joined by '; ' into one text value. A numeric column " +
                    "therefore becomes a text column as soon as one feature has several values " +
                    "(a warning names such columns). Wrap the path in FIRST() or LAST() to keep " +
                    "a single value, or in COUNT() to write their number " +
                    "('ROOFS=COUNT(core:boundary.con:RoofSurface)'). MIN(), MAX(), SUM() and AVG() " +
                    "compute one number from the numeric values ('MAX_AREA=MAX(core:boundary.gen:area)') " +
                    "and leave out all others, including numbers stored as text (a warning names " +
                    "columns where that happened). " +
                    "A path that ends on a " +
                    "sub-feature, an address, an appearance, a geometry or a complex attribute " +
                    "without a value has nothing to write and is only accepted inside COUNT(). " +
                    "Step conditions support " +
                    "comparisons, AND/OR/NOT, IS [NOT] NULL, [NOT] LIKE, [NOT] IN, [NOT] BETWEEN " +
                    "and INDEX(); spatial and temporal predicates, arithmetic and the string " +
                    "functions of --filter are not available. Only what belongs to the exported " +
                    "feature can be selected: of a feature that a relation merely references " +
                    "(such as core:generalizesTo or core:relatedTo) only the object id is available " +
                    "('core:generalizesTo.core:objectId'). Examples: 'GMLID=core:objectId', " +
                    "'HEIGHT=con:height', " +
                    "'STREET=bldg:address.core:street', 'MAIN_FUNCTION=FIRST(bldg:function)'. " +
                    "Entries that contain a comma (such as an IN list) cannot be passed on the " +
                    "command line; use the 'attributes' list of the JSON config file for those " +
                    "and for long lists. Without this option, every top-level attribute is " +
                    "exported (default behaviour). The column names featureType, OID and OBJECTID " +
                    "are reserved: every attribute table already has them.")
    private List<String> attributes;

    /**
     * Raw mapping tokens from {@code --attributes}, already comma-split
     * by picocli. The controller copies them onto the format options,
     * whose {@code buildAttributeProjection(SchemaMapping)} parses them. Empty
     * list when the option was not provided.
     */
    public List<String> getAttributes() {
        return attributes != null ? attributes : List.of();
    }
}
