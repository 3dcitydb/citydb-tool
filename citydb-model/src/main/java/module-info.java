module org.citydb.model {
    requires transitive org.citydb.config;

    exports org.citydb.model.address;
    exports org.citydb.model.appearance;
    exports org.citydb.model.change;
    exports org.citydb.model.common;
    exports org.citydb.model.encoding;
    exports org.citydb.model.feature;
    exports org.citydb.model.geometry;
    exports org.citydb.model.property;
    exports org.citydb.model.util;
    exports org.citydb.model.util.matrix;
    exports org.citydb.model.walker;

    opens org.citydb.model.feature to tools.jackson.databind;
}