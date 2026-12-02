/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.attribute;

import org.citydb.query.filter.common.Expression;
import org.citydb.query.filter.common.Sign;
import org.citydb.query.filter.encoding.FilterParseException;
import org.citydb.query.filter.encoding.FilterTextParser;
import org.citydb.query.filter.literal.PropertyRef;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser for the {@link AttributeProjection} mapping grammar:
 * <pre>
 *   mapping     := output_col '=' expression
 *   expression  := path | aggregate '(' path ')'
 *   aggregate   := 'FIRST' | 'LAST' | 'COUNT' | 'ALL'      (case-insensitive; ALL when omitted)
 *   path        := a CQL2 property reference, e.g.
 *                  con:height
 *                  con:height.con:value.core:uom
 *                  bldg:address[core:city = 'Berlin'].core:street
 *                  core:boundary.con:RoofSurface[2].core:objectId
 *                  gen:storeys::int
 *   output_col  := non-empty, without '=', '[' and ','; not one of the
 *                  fixed columns featureType, OID and OBJECTID
 * </pre>
 * The path is parsed by the CQL2 text parser of the filter module and
 * resolved by {@link PathCompiler}, so it follows the property-reference
 * rules of a {@code --filter} expression. Specific to this grammar are
 * the mapping separator, the aggregate wrapper and the limits on the
 * output column name; a negated path ({@code -con:height}) is rejected.
 * <p>
 * All errors throw {@link IllegalArgumentException} with a leading
 * "&lt;location&gt;: ..." prefix so the controller can surface where the
 * bad input is.
 */
final class AttributeProjectionParser {
    // The aggregate keywords are a closed set and no property path can
    // start with "name(", so the wrapper is recognised textually before the
    // rest is handed to the CQL2 parser (which only knows its own functions).
    private static final Pattern AGGREGATE = Pattern.compile(
            "^(FIRST|LAST|COUNT|ALL)\\s*\\((.*)\\)$", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private AttributeProjectionParser() {
    }

    static List<AttributeProjection.Mapping> parse(List<String> tokens, PathCompiler compiler) {
        List<AttributeProjection.Mapping> mappings = new ArrayList<>(tokens.size());
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < tokens.size(); i++) {
            String location = "--attributes[" + i + "]";
            AttributeProjection.Mapping mapping = parseMapping(tokens.get(i), location, compiler);
            if (!seen.add(mapping.outputColumn())) {
                throw new IllegalArgumentException(location + ": duplicate output column '"
                        + mapping.outputColumn() + "' inside --attributes (declared twice).");
            }

            mappings.add(mapping);
        }

        return mappings;
    }

    private static AttributeProjection.Mapping parseMapping(String raw, String location, PathCompiler compiler) {
        String token = raw != null ? raw.trim() : "";
        if (token.isEmpty()) {
            throw new IllegalArgumentException(location + ": mapping must not be empty.");
        }

        // The first '=' separates the column name from the expression; any
        // further '=' belongs to a step predicate of the path.
        // A '[' before it means the '=' was found inside a predicate, i.e.
        // the column name is missing altogether.
        int separator = token.indexOf('=');
        if (separator < 0 || token.lastIndexOf('[', separator) >= 0) {
            throw new IllegalArgumentException(location + ": missing '=' separating the output column from " +
                    "the property path in '" + token + "' (expected e.g. 'HEIGHT=con:height').");
        }

        String outputColumn = token.substring(0, separator).trim();
        if (outputColumn.isEmpty()) {
            throw new IllegalArgumentException(location + ": output column is empty in '" + token + "'.");
        } else if (outputColumn.indexOf(',') >= 0) {
            // The CLI splits --attributes on commas, so a name containing
            // one could never be passed on the command line.
            throw new IllegalArgumentException(location + ": output column '" + outputColumn +
                    "' contains a reserved character (',').");
        } else if (AttributeEncoder.FIXED_FIELDS.stream().anyMatch(outputColumn::equalsIgnoreCase)) {
            // Every attribute table starts with these columns and the writers
            // fill them themselves. A mapping of the same name would be
            // ignored (featureType, OBJECTID) or change the type of the
            // column ArcGIS picks features by (OID). Compared ignoring case
            // so that no column differs from a fixed one by spelling alone.
            throw new IllegalArgumentException(location + ": output column '" + outputColumn +
                    "' is reserved; every attribute table already has the columns " +
                    String.join(", ", AttributeEncoder.FIXED_FIELDS) + ".");
        }

        String expression = token.substring(separator + 1).trim();
        AttributeProjection.Aggregate aggregate = AttributeProjection.Aggregate.ALL;
        Matcher matcher = AGGREGATE.matcher(expression);
        if (matcher.matches()) {
            aggregate = AttributeProjection.Aggregate.valueOf(matcher.group(1).toUpperCase(Locale.ROOT));
            expression = matcher.group(2).trim();
        }

        if (expression.isEmpty()) {
            throw new IllegalArgumentException(location + ": the property path of output column '" +
                    outputColumn + "' is empty.");
        }

        try {
            return new AttributeProjection.Mapping(outputColumn, aggregate,
                    compiler.compile(parsePath(expression)));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(location + ": '" + expression + "': " + e.getMessage(), e);
        }
    }

    private static PropertyRef parsePath(String expression) {
        Expression parsed;
        try {
            parsed = FilterTextParser.newInstance().parse(expression);
        } catch (FilterParseException e) {
            throw new IllegalArgumentException("not a valid property path (" + e.getMessage() + ").", e);
        }

        if (parsed instanceof PropertyRef propertyRef) {
            if (propertyRef.getSign() == Sign.MINUS) {
                throw new IllegalArgumentException("a property path cannot be negated; arithmetic is not " +
                        "supported in attribute expressions.");
            }

            return propertyRef.first();
        }

        throw new IllegalArgumentException("expected a property path such as 'con:height' or " +
                "'bldg:address.core:street', not a filter expression. Conditions belong in square brackets " +
                "on a path step.");
    }
}
