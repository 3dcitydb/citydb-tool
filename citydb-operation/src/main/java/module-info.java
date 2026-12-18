module org.citydb.operation {
    requires org.citydb.config;
    requires transitive org.citydb.database;

    exports org.citydb.operation.deleter;
    exports org.citydb.operation.deleter.common;
    exports org.citydb.operation.deleter.feature;
    exports org.citydb.operation.deleter.options;
    exports org.citydb.operation.deleter.util;
    exports org.citydb.operation.exporter;
    exports org.citydb.operation.exporter.address;
    exports org.citydb.operation.exporter.appearance;
    exports org.citydb.operation.exporter.common;
    exports org.citydb.operation.exporter.feature;
    exports org.citydb.operation.exporter.geometry;
    exports org.citydb.operation.exporter.hierarchy;
    exports org.citydb.operation.exporter.options;
    exports org.citydb.operation.exporter.property;
    exports org.citydb.operation.exporter.util;
    exports org.citydb.operation.importer;
    exports org.citydb.operation.importer.address;
    exports org.citydb.operation.importer.appearance;
    exports org.citydb.operation.importer.common;
    exports org.citydb.operation.importer.feature;
    exports org.citydb.operation.importer.geometry;
    exports org.citydb.operation.importer.options;
    exports org.citydb.operation.importer.property;
    exports org.citydb.operation.importer.reference;
    exports org.citydb.operation.importer.util;
    exports org.citydb.operation.util;

    opens org.citydb.operation.deleter to tools.jackson.databind;
    opens org.citydb.operation.exporter to tools.jackson.databind;
    opens org.citydb.operation.exporter.options to tools.jackson.databind;
    opens org.citydb.operation.importer to tools.jackson.databind;
}