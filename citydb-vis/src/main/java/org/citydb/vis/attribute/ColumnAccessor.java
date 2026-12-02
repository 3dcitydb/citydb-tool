/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.attribute;

import org.citydb.model.address.Address;
import org.citydb.model.appearance.Appearance;
import org.citydb.model.appearance.Color;
import org.citydb.model.appearance.SurfaceData;
import org.citydb.model.appearance.Texture;
import org.citydb.model.appearance.WrapMode;
import org.citydb.model.appearance.X3DMaterial;
import org.citydb.model.common.ExternalFile;
import org.citydb.model.feature.Feature;
import org.citydb.model.geometry.ImplicitGeometry;
import org.citydb.model.property.ArrayValue;
import org.citydb.model.property.Attribute;
import org.citydb.model.property.GeometryProperty;
import org.citydb.model.property.ImplicitGeometryProperty;
import org.citydb.model.property.ImplicitGeometryReference;
import org.citydb.model.property.Value;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Reads a database column from the exported in-memory object model.
 * <p>
 * Most of a property path is walked by name: a property stored in a row of
 * its own is a child node of the object model. The properties the schema
 * mapping describes as columns of a row that has already been reached are
 * not. The object model exposes them as plain getters that carry no name:
 * <ul>
 *   <li>columns of the {@code FEATURE} table, such as {@code core:objectId}
 *       or {@code core:creationDate}, on {@link Feature};</li>
 *   <li>the object id of a feature that is only referenced, which is all
 *       a {@link PathEvaluator.FeatureReference} knows of it;</li>
 *   <li>columns of the {@code ADDRESS} table, such as {@code core:street},
 *       on {@link Address};</li>
 *   <li>the value columns of a {@code PROPERTY} row on {@link Attribute}.
 *       One row carries several at once — a measure keeps its number in
 *       {@code val_double} and its unit in {@code val_uom}, an external
 *       reference its target in {@code val_uri} and its information system
 *       in {@code val_codespace} — and only the schema mapping knows which
 *       sub-property ({@code core:uom}, {@code core:targetResource}, ...)
 *       means which of them;</li>
 *   <li>{@code val_lod} of a {@code PROPERTY} row that holds a geometry or
 *       an implicit geometry, on {@link GeometryProperty} and
 *       {@link ImplicitGeometryProperty};</li>
 *   <li>columns of the {@code IMPLICIT_GEOMETRY} table. A path reaches an
 *       implicit geometry only through the property that holds it, so they
 *       are read through {@link ImplicitGeometryProperty} as well;</li>
 *   <li>columns of the {@code APPEARANCE} table on {@link Appearance}, and
 *       of the {@code SURFACE_DATA} table (with the MIME type of its
 *       {@code TEX_IMAGE} row) on {@link SurfaceData}.</li>
 * </ul>
 * The column name is the one identifier the schema mapping and the object
 * model share for these values, so it is the key here. Keying by column
 * rather than by property name also covers every data type at once,
 * including those of an ADE: the {@code PROPERTY} table has a fixed set of
 * value columns however many properties are mapped onto them.
 * <p>
 * Only columns that fit a table cell are listed: numbers, strings,
 * timestamps, and the array of an attribute, which is written as text.
 * Geometries and embedded content have no reader on purpose. Nor have the
 * columns that do not arrive as they are stored: {@code image_uri} and
 * {@code reference_to_library} are replaced by the name of the file the
 * exporter writes, the transformation matrix of an implicit geometry
 * ({@code val_array} on its property) is rewritten for the target
 * reference system before the feature is written, and {@code is_global}
 * is not part of the object model.
 * <p>
 * {@link PathCompiler} checks {@link #isSupported} for every column a path
 * selects, so an unsupported column fails when the projection is built
 * instead of silently producing an empty table column. Supporting another
 * column = adding one entry for the matching class.
 * <p>
 * Timestamps are returned as {@link java.time.OffsetDateTime} so step
 * predicates can compare them; they are turned into ISO-8601 strings only
 * when the value is written to the attribute table. Booleans are returned
 * as 1 or 0, which is how the {@code PROPERTY} table stores them, and
 * colors as {@code #RRGGBBAA}.
 */
final class ColumnAccessor {
    /** Separates the elements of an array value, and the values the ALL aggregate joins. */
    static final String VALUE_SEPARATOR = "; ";

    // Keyed by the class a path context stands for; a source is matched
    // by instance, so the subclasses of SurfaceData share one entry.
    private static final Map<Class<?>, Map<String, Function<Object, Object>>> COLUMNS = new LinkedHashMap<>();

    // The order in which the value of an attribute is looked up when the
    // column is not known. A generic attribute fills one of these columns,
    // so the order rarely matters; it does for the predefined types that
    // fill two, such as a description with a reference (string, then URI).
    private static final List<String> DETECTION_ORDER = List.of(
            "val_int", "val_double", "val_string", "val_timestamp", "val_uri", "val_array");

    static {
        // The database IDs are not part of the feature itself; the exporter
        // records them in the descriptor of every feature it reads.
        register(Feature.class, "id", f -> f.getDescriptor().map(d -> d.getId()).orElse(null));
        register(Feature.class, "objectclass_id",
                f -> f.getDescriptor().map(d -> (long) d.getObjectClassId()).orElse(null));
        register(Feature.class, "objectid", f -> f.getObjectId().orElse(null));
        register(Feature.class, "identifier", f -> f.getIdentifier().orElse(null));
        register(Feature.class, "identifier_codespace", f -> f.getIdentifierCodeSpace().orElse(null));
        register(Feature.class, "creation_date", f -> f.getCreationDate().orElse(null));
        register(Feature.class, "termination_date", f -> f.getTerminationDate().orElse(null));
        register(Feature.class, "valid_from", f -> f.getValidFrom().orElse(null));
        register(Feature.class, "valid_to", f -> f.getValidTo().orElse(null));
        register(Feature.class, "last_modification_date", f -> f.getLastModificationDate().orElse(null));
        register(Feature.class, "updating_person", f -> f.getUpdatingPerson().orElse(null));
        register(Feature.class, "reason_for_update", f -> f.getReasonForUpdate().orElse(null));
        register(Feature.class, "lineage", f -> f.getLineage().orElse(null));

        register(PathEvaluator.FeatureReference.class, "objectid", PathEvaluator.FeatureReference::objectId);

        register(Address.class, "objectid", a -> a.getObjectId().orElse(null));
        register(Address.class, "identifier", a -> a.getIdentifier().orElse(null));
        register(Address.class, "identifier_codespace", a -> a.getIdentifierCodeSpace().orElse(null));
        register(Address.class, "street", a -> a.getStreet().orElse(null));
        register(Address.class, "house_number", a -> a.getHouseNumber().orElse(null));
        register(Address.class, "po_box", a -> a.getPoBox().orElse(null));
        register(Address.class, "zip_code", a -> a.getZipCode().orElse(null));
        register(Address.class, "city", a -> a.getCity().orElse(null));
        register(Address.class, "state", a -> a.getState().orElse(null));
        register(Address.class, "country", a -> a.getCountry().orElse(null));

        register(Attribute.class, "val_int", a -> a.getIntValue().orElse(null));
        register(Attribute.class, "val_double", a -> a.getDoubleValue().orElse(null));
        register(Attribute.class, "val_string", a -> a.getStringValue().orElse(null));
        register(Attribute.class, "val_timestamp", a -> a.getTimeStamp().orElse(null));
        register(Attribute.class, "val_uri", a -> a.getURI().orElse(null));
        register(Attribute.class, "val_codespace", a -> a.getCodeSpace().orElse(null));
        register(Attribute.class, "val_uom", a -> a.getUom().orElse(null));
        register(Attribute.class, "val_array", a -> formatArrayValue(a.getArrayValue().orElse(null)));

        register(GeometryProperty.class, "val_lod", p -> p.getLod().orElse(null));

        register(ImplicitGeometryProperty.class, "val_lod", p -> p.getLod().orElse(null));
        // A prototype used a second time within one feature is only
        // referenced; the reference still tells its object id.
        register(ImplicitGeometryProperty.class, "objectid", p -> p.getObject()
                .flatMap(ImplicitGeometry::getObjectId)
                .or(() -> p.getReference().map(ImplicitGeometryReference::getObjectId))
                .orElse(null));
        register(ImplicitGeometryProperty.class, "mime_type", p -> p.getObject()
                .flatMap(ImplicitGeometry::getLibraryObject)
                .flatMap(ExternalFile::getMimeType).orElse(null));
        register(ImplicitGeometryProperty.class, "mime_type_codespace", p -> p.getObject()
                .flatMap(ImplicitGeometry::getLibraryObject)
                .flatMap(ExternalFile::getMimeTypeCodeSpace).orElse(null));

        register(Appearance.class, "objectid", a -> a.getObjectId().orElse(null));
        register(Appearance.class, "identifier", a -> a.getIdentifier().orElse(null));
        register(Appearance.class, "identifier_codespace", a -> a.getIdentifierCodeSpace().orElse(null));
        register(Appearance.class, "theme", a -> a.getTheme().orElse(null));

        surfaceData("objectid", s -> s.getObjectId().orElse(null));
        surfaceData("identifier", s -> s.getIdentifier().orElse(null));
        surfaceData("identifier_codespace", s -> s.getIdentifierCodeSpace().orElse(null));
        surfaceData("is_front", s -> toNumber(s.isFront().orElse(null)));
        material("x3d_shininess", m -> m.getShininess().orElse(null));
        material("x3d_transparency", m -> m.getTransparency().orElse(null));
        material("x3d_ambient_intensity", m -> m.getAmbientIntensity().orElse(null));
        material("x3d_specular_color", m -> m.getSpecularColor().map(Color::toRGBA).orElse(null));
        material("x3d_diffuse_color", m -> m.getDiffuseColor().map(Color::toRGBA).orElse(null));
        material("x3d_emissive_color", m -> m.getEmissiveColor().map(Color::toRGBA).orElse(null));
        material("x3d_is_smooth", m -> toNumber(m.getIsSmooth().orElse(null)));
        texture("mime_type", t -> t.getTextureImage().flatMap(ExternalFile::getMimeType).orElse(null));
        texture("mime_type_codespace",
                t -> t.getTextureImage().flatMap(ExternalFile::getMimeTypeCodeSpace).orElse(null));
        texture("tex_wrap_mode", t -> t.getWrapMode().map(WrapMode::getDatabaseValue).orElse(null));
        texture("tex_border_color", t -> t.getBorderColor().map(Color::toRGBA).orElse(null));
    }

    private ColumnAccessor() {
    }

    private static <T> void register(Class<T> type, String column, Function<T, Object> getter) {
        COLUMNS.computeIfAbsent(type, k -> new HashMap<>())
                .put(column, source -> getter.apply(type.cast(source)));
    }

    private static void surfaceData(String column, Function<SurfaceData<?>, Object> getter) {
        COLUMNS.computeIfAbsent(SurfaceData.class, k -> new HashMap<>())
                .put(column, source -> getter.apply((SurfaceData<?>) source));
    }

    // The columns of a material or a texture are empty on the other kind
    // of surface data, as they are in the SURFACE_DATA table.
    private static void material(String column, Function<X3DMaterial, Object> getter) {
        surfaceData(column, s -> s instanceof X3DMaterial material ? getter.apply(material) : null);
    }

    private static void texture(String column, Function<Texture<?>, Object> getter) {
        surfaceData(column, s -> s instanceof Texture<?> texture ? getter.apply(texture) : null);
    }

    private static Long toNumber(Boolean value) {
        return value != null ? (value ? 1L : 0L) : null;
    }

    /**
     * Whether {@code column} can be read from objects of {@code type}, one
     * of the classes the columns are listed for above.
     */
    static boolean isSupported(Class<?> type, String column) {
        Map<String, Function<Object, Object>> columns = COLUMNS.get(type);
        return columns != null && columns.containsKey(column);
    }

    /**
     * Read {@code column} from {@code source}. Returns {@code null} when the
     * column is empty, unsupported, or {@code source} is none of the objects
     * columns are read from.
     */
    static Object read(Object source, String column) {
        for (Map.Entry<Class<?>, Map<String, Function<Object, Object>>> entry : COLUMNS.entrySet()) {
            if (entry.getKey().isInstance(source)) {
                Function<Object, Object> getter = entry.getValue().get(column);
                return getter != null ? getter.apply(source) : null;
            }
        }

        return null;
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
        Map<String, Function<Object, Object>> columns = COLUMNS.get(Attribute.class);
        for (String column : DETECTION_ORDER) {
            Object value = columns.get(column).apply(attribute);
            if (value != null) {
                return value;
            }
        }

        return null;
    }

    /**
     * Render an array as its raw element values joined by
     * {@link #VALUE_SEPARATOR}. An attribute table has no array type both
     * output formats share, so an array is written as text. Returns
     * {@code null} for a missing or empty array so it reads as no value.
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
