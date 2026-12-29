/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.exporter.geometry;

import org.citydb.model.common.Matrix4x4;
import org.citydb.model.geometry.Coordinate;
import org.citydb.model.geometry.MultiPoint;
import org.citydb.model.geometry.Point;
import org.citydb.model.property.ImplicitGeometryProperty;
import org.citydb.model.util.matrix.Matrix;
import org.citydb.operation.exporter.ExportException;
import org.citydb.operation.exporter.ExportHelper;
import org.citydb.operation.exporter.common.DatabaseExporter;
import org.citydb.sqlbuilder.literal.Placeholder;
import org.citydb.sqlbuilder.query.Select;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class ImplicitGeometryReprojector extends DatabaseExporter {
    private static final int POINTS_PER_PROPERTY = 4;

    public ImplicitGeometryReprojector(ExportHelper helper) throws SQLException {
        super(helper);
        Select select = Select.newInstance()
                .select(adapter.getGeometryAdapter().getSpatialOperationHelper()
                        .transform(Placeholder.empty(), helper.getSRID()));
        adapter.getSchemaAdapter().getDummyTable().ifPresent(select::from);
        stmt = helper.getConnection().prepareStatement(select.toSql());
    }

    public void reproject(List<ImplicitGeometryProperty> properties) throws ExportException, SQLException {
        List<ImplicitGeometryProperty> candidates = properties.stream()
                .filter(property -> property.getReferencePoint().isPresent())
                .toList();
        if (candidates.isEmpty()) {
            return;
        }

        List<Point> points = new ArrayList<>(candidates.size() * POINTS_PER_PROPERTY);
        candidates.forEach(property -> getPoints(property).stream()
                .map(Point::of)
                .forEach(points::add));

        List<Point> reprojected = transform(MultiPoint.of(points)
                .setSRID(adapter.getDatabaseMetadata().getSpatialReference().getSRID()));
        if (reprojected.size() != points.size()) {
            throw new ExportException("Failed to reproject implicit geometries.");
        }

        for (int i = 0; i < candidates.size(); i++) {
            int index = i * POINTS_PER_PROPERTY;
            ImplicitGeometryProperty property = candidates.get(i);
            update(property, reprojected.subList(index, index + POINTS_PER_PROPERTY).stream()
                    .map(Point::getCoordinate)
                    .toList());
            property.getReferencePoint().ifPresent(referencePoint -> referencePoint
                    .setSRID(helper.getSRID())
                    .setSrsIdentifier(helper.getSrsIdentifier()));
        }
    }

    private List<Point> transform(MultiPoint points) throws ExportException, SQLException {
        adapter.getSchemaAdapter().getSqlHelper().setValue(stmt, 1, points);
        try (ResultSet rs = stmt.executeQuery()) {
            MultiPoint result = rs.next() ? getGeometry(rs.getObject(1), MultiPoint.class) : null;
            return result != null ? result.getPoints() : List.of();
        }
    }

    private List<Coordinate> getPoints(ImplicitGeometryProperty property) {
        Coordinate referencePoint = property.getReferencePoint().orElseThrow().getCoordinate();
        Matrix4x4 matrix = getTransformationMatrix(property);
        double x = referencePoint.getX() + matrix.get(0, 3);
        double y = referencePoint.getY() + matrix.get(1, 3);
        double z = referencePoint.getZ() + matrix.get(2, 3);
        return List.of(Coordinate.of(x, y, z),
                Coordinate.of(x + 1, y, z),
                Coordinate.of(x, y + 1, z),
                Coordinate.of(x, y, z + 1));
    }

    private void update(ImplicitGeometryProperty property, List<Coordinate> points) {
        Coordinate anchor = points.getFirst();
        Matrix conversion = Matrix.identity(4, 4);
        for (int i = 0; i < 3; i++) {
            Coordinate point = points.get(i + 1);
            conversion.set(0, i, point.getX() - anchor.getX())
                    .set(1, i, point.getY() - anchor.getY())
                    .set(2, i, point.getZ() - anchor.getZ());
        }

        // the translation is part of the anchor point, which becomes the new reference point
        Matrix matrix = getTransformationMatrix(property).copy()
                .set(0, 3, 0)
                .set(1, 3, 0)
                .set(2, 3, 0);

        property.setTransformationMatrix(Matrix4x4.of(conversion.times(matrix)))
                .setReferencePoint(Point.of(Coordinate.of(anchor.getX(), anchor.getY(), anchor.getZ())));
    }

    private Matrix4x4 getTransformationMatrix(ImplicitGeometryProperty property) {
        return property.getTransformationMatrix().orElseGet(Matrix4x4::identity);
    }
}
