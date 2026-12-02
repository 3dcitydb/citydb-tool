/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.attribute;

import org.citydb.model.address.Address;
import org.citydb.model.feature.Feature;
import org.citydb.model.property.ArrayValue;
import org.citydb.model.property.Attribute;
import org.citydb.model.property.Value;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Reads a database column from the exported in-memory object model.
 * <p>
 * Most of a property path is walked by name: a property stored in a row of
 * its own is a child node of the object model. Three kinds of properties
 * are not. The schema mapping describes them as columns of a row that has
 * already been reached, and the object model exposes them as plain getters
 * that carry no name:
 * <ul>
 *   <li>columns of the {@code FEATURE} table, such as {@code core:objectId}
 *       or {@code core:creationDate}, on {@link Feature};</li>
 *   <li>columns of the {@code ADDRESS} table, such as {@code core:street},
 *       on {@link Address};</li>
 *   <li>the value columns of a {@code PROPERTY} row on {@link Attribute}.
 *       One row carries several at once — a measure keeps its number in
 *       {@code val_double} and its unit in {@code val_uom}, an external
 *       reference its target in {@code val_uri} and its information system
 *       in {@code val_codespace} — and only the schema mapping knows which
 *       sub-property ({@code core:uom}, {@code core:targetResource}, ...)
 *       means which of them.</li>
 * </ul>
 * The column name is the one identifier the schema mapping and the object
 * model share for these values, so it is the key here. Keying by column
 * rather than by property name also covers every data type at once,
 * including those of an ADE: the {@code PROPERTY} table has a fixed set of
 * value columns however many properties are mapped onto them.
 * <p>
 * {@link PathCompiler} checks {@link #isSupported} for every column a path
 * selects, so an unsupported column fails when the projection is built
 * instead of silently producing an empty table column. Supporting another
 * column = adding one entry to the matching map.
 * <p>
 * Timestamps are returned as {@link java.time.OffsetDateTime} so step
 * predicates can compare them; they are turned into ISO-8601 strings only
 * when the value is written to the attribute table.
 */
final class ColumnAccessor {
    /** Separates the elements of an array value, and the values the ALL aggregate joins. */
    static final String VALUE_SEPARATOR = "; ";

    private static final Map<String, Function<Feature, Object>> FEATURE_COLUMNS = new HashMap<>();
    private static final Map<String, Function<Address, Object>> ADDRESS_COLUMNS = new HashMap<>();
    private static final Map<String, Function<Attribute, Object>> ATTRIBUTE_COLUMNS = new HashMap<>();

    // The order in which the value of an attribute is looked up when the
    // column is not known. A generic attribute fills one of these columns,
    // so the order rarely matters; it does for the predefined types that
    // fill two, such as a description with a reference (string, then URI).
    private static final List<String> DETECTION_ORDER = List.of(
            "val_int", "val_double", "val_string", "val_timestamp", "val_uri", "val_array");

    static {
        // The database IDs are not part of the feature itself; the exporter
        // records them in the descriptor of every feature it reads.
        FEATURE_COLUMNS.put("id", f -> f.getDescriptor().map(d -> d.getId()).orElse(null));
        FEATURE_COLUMNS.put("objectclass_id",
                f -> f.getDescriptor().map(d -> (long) d.getObjectClassId()).orElse(null));
        FEATURE_COLUMNS.put("objectid", f -> f.getObjectId().orElse(null));
        FEATURE_COLUMNS.put("identifier", f -> f.getIdentifier().orElse(null));
        FEATURE_COLUMNS.put("identifier_codespace", f -> f.getIdentifierCodeSpace().orElse(null));
        FEATURE_COLUMNS.put("creation_date", f -> f.getCreationDate().orElse(null));
        FEATURE_COLUMNS.put("termination_date", f -> f.getTerminationDate().orElse(null));
        FEATURE_COLUMNS.put("valid_from", f -> f.getValidFrom().orElse(null));
        FEATURE_COLUMNS.put("valid_to", f -> f.getValidTo().orElse(null));
        FEATURE_COLUMNS.put("last_modification_date", f -> f.getLastModificationDate().orElse(null));
        FEATURE_COLUMNS.put("updating_person", f -> f.getUpdatingPerson().orElse(null));
        FEATURE_COLUMNS.put("reason_for_update", f -> f.getReasonForUpdate().orElse(null));
        FEATURE_COLUMNS.put("lineage", f -> f.getLineage().orElse(null));

        ADDRESS_COLUMNS.put("objectid", a -> a.getObjectId().orElse(null));
        ADDRESS_COLUMNS.put("identifier", a -> a.getIdentifier().orElse(null));
        ADDRESS_COLUMNS.put("identifier_codespace", a -> a.getIdentifierCodeSpace().orElse(null));
        ADDRESS_COLUMNS.put("street", a -> a.getStreet().orElse(null));
        ADDRESS_COLUMNS.put("house_number", a -> a.getHouseNumber().orElse(null));
        ADDRESS_COLUMNS.put("po_box", a -> a.getPoBox().orElse(null));
        ADDRESS_COLUMNS.put("zip_code", a -> a.getZipCode().orElse(null));
        ADDRESS_COLUMNS.put("city", a -> a.getCity().orElse(null));
        ADDRESS_COLUMNS.put("state", a -> a.getState().orElse(null));
        ADDRESS_COLUMNS.put("country", a -> a.getCountry().orElse(null));
        ADDRESS_COLUMNS.put("free_text", a -> formatArrayValue(a.getFreeText().orElse(null)));
        ADDRESS_COLUMNS.put("content", a -> a.getGenericContent().orElse(null));
        ADDRESS_COLUMNS.put("content_mime_type", a -> a.getGenericContentMimeType().orElse(null));

        ATTRIBUTE_COLUMNS.put("val_int", a -> a.getIntValue().orElse(null));
        ATTRIBUTE_COLUMNS.put("val_double", a -> a.getDoubleValue().orElse(null));
        ATTRIBUTE_COLUMNS.put("val_string", a -> a.getStringValue().orElse(null));
        ATTRIBUTE_COLUMNS.put("val_timestamp", a -> a.getTimeStamp().orElse(null));
        ATTRIBUTE_COLUMNS.put("val_uri", a -> a.getURI().orElse(null));
        ATTRIBUTE_COLUMNS.put("val_codespace", a -> a.getCodeSpace().orElse(null));
        ATTRIBUTE_COLUMNS.put("val_uom", a -> a.getUom().orElse(null));
        ATTRIBUTE_COLUMNS.put("val_array", a -> formatArrayValue(a.getArrayValue().orElse(null)));
        ATTRIBUTE_COLUMNS.put("val_content", a -> a.getGenericContent().orElse(null));
        ATTRIBUTE_COLUMNS.put("val_content_mime_type", a -> a.getGenericContentMimeType().orElse(null));
    }

    private ColumnAccessor() {
    }

    /**
     * Whether {@code column} can be read from objects of {@code type}
     * ({@link Feature}, {@link Address} or {@link Attribute}).
     */
    static boolean isSupported(Class<?> type, String column) {
        if (type == Feature.class) {
            return FEATURE_COLUMNS.containsKey(column);
        } else if (type == Address.class) {
            return ADDRESS_COLUMNS.containsKey(column);
        } else if (type == Attribute.class) {
            return ATTRIBUTE_COLUMNS.containsKey(column);
        } else {
            return false;
        }
    }

    /**
     * Read {@code column} from {@code source}. Returns {@code null} when the
     * column is empty, unsupported, or {@code source} is not a feature,
     * address or attribute.
     */
    static Object read(Object source, String column) {
        if (source instanceof Feature feature) {
            Function<Feature, Object> getter = FEATURE_COLUMNS.get(column);
            return getter != null ? getter.apply(feature) : null;
        } else if (source instanceof Address address) {
            Function<Address, Object> getter = ADDRESS_COLUMNS.get(column);
            return getter != null ? getter.apply(address) : null;
        } else if (source instanceof Attribute attribute) {
            Function<Attribute, Object> getter = ATTRIBUTE_COLUMNS.get(column);
            return getter != null ? getter.apply(attribute) : null;
        } else {
            return null;
        }
    }

    /**
     * The value an attribute stores, whichever column it is in. Used for a
     * generic attribute referenced without a {@code ::type} cast, where the
     * schema mapping cannot name the column but the object model knows
     * which one is filled, and for the default extraction without a
     * projection. Returns {@code null} for an attribute without a value,
     * such as a generic attribute set.
     */
    static Object detectValue(Attribute attribute) {
        for (String column : DETECTION_ORDER) {
            Object value = ATTRIBUTE_COLUMNS.get(column).apply(attribute);
            if (value != null) {
                return value;
            }
        }

        return null;
    }

    /**
     * Render an array as its raw element values joined by
     * {@link #VALUE_SEPARATOR}. {@link ArrayValue} does not override
     * {@code toString()}, so it cannot be written to a cell as it is.
     * Returns {@code null} for a missing or empty array so it reads as
     * no value.
     */
    static String formatArrayValue(ArrayValue array) {
        if (array == null || array.isEmpty()) {
            return null;
        }

        StringBuilder text = new StringBuilder();
        for (Value value : array.getValues()) {
            if (!text.isEmpty()) {
                text.append(VALUE_SEPARATOR);
            }

            text.append(value.rawValue());
        }

        return text.toString();
    }
}
