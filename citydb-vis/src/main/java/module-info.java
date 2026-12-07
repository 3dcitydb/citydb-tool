module org.citydb.vis {
    requires org.citydb.io;
    requires org.citydb.database;
    requires org.citydb.query;
    requires tools.jackson.databind;
    requires org.slf4j;
    requires texture.atlas.creator;
    requires java.desktop;
    requires java.net.http;

    exports org.citydb.vis;
    exports org.citydb.vis.appearance;
    exports org.citydb.vis.geometry;
    exports org.citydb.vis.options;
    exports org.citydb.vis.styling;

    opens org.citydb.vis.model.i3s to tools.jackson.databind;
    opens org.citydb.vis.model.tiles3d to tools.jackson.databind;
    opens org.citydb.vis.model.tiles3d.v1_1 to tools.jackson.databind;
    opens org.citydb.vis.options to tools.jackson.databind;

    provides org.citydb.io.IOAdapter with
            org.citydb.vis.I3SAdapter,
            org.citydb.vis.Tiles3DAdapter;
}
