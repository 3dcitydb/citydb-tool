# Changelog

## [Unreleased]

### Added
- Added the `schema describe` command for showing the feature types and data types of the database schema with their
  properties, supertypes and subtypes, either on the console or as JSON.
- Added the `schema list` command for listing the feature types and data types, optionally as a tree.
- Added ID lists to the `export`, `delete` and `import` commands for processing only the listed features. The IDs can
  be given directly or in a CSV file, either on the command line or in the JSON configuration.
- Added API support for restricting database queries to a list of feature IDs with the new `FeatureIdTable`.
- Added the `"propertyOptions"` export configuration for excluding properties per feature type and for renaming
  generic attributes. Rules defined for a feature type apply to its subtypes, and wildcards are supported.
- Added support for property names containing a dot in filter expressions. The dot must be escaped as `\.`.
- Added `@` for testing the value of a property in a condition on this property in filter expressions.
- Added support for more forms of SRS identifiers, such as `EPSG:25832+7837` and `OGC:CRS84h`.
- Added API support for getting the axis order of a coordinate reference system with `SrsHelper.getAxisOrder`.

### Changed
- **Breaking**: The API for reading ID lists from CSV files changed: `IdList` was replaced by `IdListReader`,
  `IdListException` by `CsvException`, and `IdListPreviewer` was removed.
- The `--id` option of the `import` commands no longer discards the other filter options of a configuration file but is
  combined with them.
- Input files found in a directory, with a glob pattern or in a ZIP file are now processed in alphabetical order.

### Fixed
- Fixed an issue where property names that must be quoted in filter expressions, such as names with spaces or hyphens,
  were written without or with misplaced quotes.
- Fixed an issue where a backslash in a quoted property name was dropped in filter expressions.
- Fixed an issue where `S_DWITHIN` and `S_BEYOND` predicates with a distance of 0 were written without the distance.
- Fixed an issue where the LoD filter of the `export` command removed nested features without geometry, such as
  storeys, when it removed geometry elsewhere in the same feature.
- Fixed an issue where the `export` command failed if a nested feature that is excluded by the validity settings, such
  as a terminated subfeature, references its top-level feature.
- Fixed an issue where surface data was lost during import when it was referenced via XLink but defined in an
  appearance excluded by the theme filter.
- Fixed an issue where properties nested more than two levels deep were assigned to the wrong parent during import,
  which flattened the hierarchy of nested attributes.
- Fixed an issue where geometries or entire top-level features were lost during import when using `--use-lod4-as-lod3`,
  for example if the LoD4 is a single surface or curve, or cannot be converted to LoD3.
- Fixed an issue where texture coordinates were lost during import when a texture of a global appearance has several
  targets for the same polygon.
- Fixed an issue where surface data shared by several global appearances was imported for only one of them.
- Fixed an issue where the texture coordinates of polygons with reversed orientation were imported in the wrong order.
- Fixed an issue where a filter on a generic attribute of a feature also matched attributes with the same name that
  are nested in another generic attribute, such as a generic attribute set.
- Fixed an issue where the `info` command listed attributes nested in a generic attribute set as generic attributes
  of the feature type.
- Fixed an issue where `generatedAt` in the JSON output of the `info` command was given in local time instead of UTC.
- Fixed an issue where features centered on the left or bottom edge of an auto-computed tiling extent were missing from
  tiled exports.
- Fixed an issue where exports with `--tile-dimension` failed if the auto-computed tiling extent has no width or height.
- Fixed an issue where tiled exports without a tiling extent failed if no features match the query.
- Fixed an issue where tiled exports were empty for coordinate reference systems with north as the first axis.
- Fixed an issue where the `--bbox` option of the `import` commands compared the bounding box with the original
  coordinates instead of those transformed with the `--transform` option.
- Fixed an issue where the extent written to the output file by the `export` commands was not transformed with the
  `--transform` option.
- Fixed an issue where implicit geometries were misplaced in exports with another CRS than that of the database, because
  the transformation matrix was not adapted to the target CRS.
- Fixed an issue where polygons with reversed orientation were exported with the wrong orientation.
- Fixed an issue where geometries stored with a deprecated property, such as `lod4Geometry`, were missing in CityGML 1.0
  exports, and implicit geometries were missing in CityGML 2.0 exports if the feature has no other deprecated geometry.
- Fixed an issue where the `export cityjson` command rounded coordinates in degrees to 3 decimal places by default.
- Fixed an issue where CityJSON exports contained no reference system if the SRS name cannot be used in CityJSON.
- Fixed an issue where CityJSON exports contained no reference system if no features were exported or the first feature
  has no envelope.
- Fixed an issue where template geometries could be lost in CityJSON exports in JSON lines format.
- Fixed an issue where template geometries were written with LoD4 in CityJSON exports in JSON lines format.
- Fixed an issue where the WKT parser reported an unsupported token with an unreadable character instead of an
  unexpected end of text for incomplete WKT input.
- Fixed an issue where `export cityjson` with `--replace-templates` and `--no-json-lines` only wrote a geometry for the
  first of several features sharing a template geometry.

## [2.0.0] - 2026-12-09

### Added
- Added the `--lod` and `--lod-mode` options to the `import citygml` and `import cityjson` commands for filtering
  geometries by LoD.
- Added support for defining a mapping of CityJSON LoDs in the `import cityjson` command.
- Added support for `GEOMETRYCOLLECTION` geometry literals in CQL2 filter expressions.
- Added API support for choosing how the LoD filter searches matching features. By default, the decision is based on
  the planner statistics of the database.
- Added API support for restricting database queries to features stored in a temporary table.
- Added API support for referencing texture images and library objects by URI instead of writing them to files when
  exporting.
- Added the `--db-type` option and the `CITYDB_TYPE` environment variable for selecting the database system to
  connect to.
- Added the `databaseType` property to the connection details in the JSON output of the `connect` and `info`
  commands.
- Added the `--texture-buckets` option to the `export` commands for distributing texture files over subfolders.

### Changed
- **Breaking**: Java 21 is now the minimum required version for using citydb-tool.
- **Breaking**: The LoD filter of the `export` commands always searches the entire feature including all its contained
  features for matching LoDs. The `--lod-search-depth` option and the `searchDepth` setting of the JSON configuration
  were removed.
- **Breaking**: The `SchemaAdapter` methods for the LoD filter changed: `getRecursiveLodQuery` was replaced by
  `getLodHelper` with a new `LodHelper`.
- **Breaking**: The `delete` command always terminates contained features together with the terminated features, so
  every feature below a terminated feature is terminated itself. The `--no-terminate-all` option and the
  `terminateWithSubFeatures` setting of the JSON configuration were removed.
- **Breaking**: The `--index-mode` option and the `indexMode` setting of the JSON configuration were removed from
  the `delete` command. Dropping indexes rarely pays off for deletes, as finding the features to delete relies on them.
- **Breaking**: Moved `SequentialWriter` from `citydb-cli` to `citydb-io` so that it can be reused outside the CLI.
- **Breaking**: The `DeleteHelper` methods `deleteFeatures` and `terminateFeatures` no longer return the affected
  feature IDs but pass them to an optional consumer, so that large results are not kept in memory.
- **Breaking**: The `TempTableHelper` interface has a new method `getAnalyzeTempTable` for collecting statistics on
  temporary tables. Temporary tables are analyzed after they have been filled, for example the page table of tiled
  exports.
- **Breaking**: The `TempTableHelper` interface has the new methods `getSchema` and `getCreateTempTableIndex`, so
  that the database adapter decides in which schema temporary tables and their indexes are created.
- **Breaking**: Validity settings are now part of the query. In the JSON configuration, `validityOptions` moved to
  `query.validity`. A query without validity settings selects valid features only. Previously, a query executed
  through the API selected all features. Use `Validity.all()` to select all features.
- **Breaking**: Renamed the `databaseName` property of database connections to `databaseType`, both in the JSON
  configuration and in the `ConnectionDetails` API.
- **Breaking**: Added the abstract `modulo` method to `OperationHelper`, which database adapters must implement.
- Improved the performance of the LoD filter for LoDs that only few features in the database have.
- When importing, a contained feature without creation date inherits the creation date of its parent, and a contained
  feature below a terminated feature is terminated with the termination date of its parent. Its own termination date
  is only kept if it is earlier.
- When exporting, the creation and termination dates of contained features are written if they differ from the dates
  of their parent.
- Exporting with `--validity invalid` exports features with the subfeatures they had at termination. Previously, it
  exported all terminated subfeatures, including ones terminated earlier, and skipped still valid ones.
- Descending sorts by the feature ID use the primary key index.
- The start scripts no longer set the `APP_HOME` and `WORKING_DIR` environment variables.
- The start scripts make all default JDK modules available, so that plugins can use JDK modules not required by
  citydb-tool itself.

### Fixed
- Fixed validity options not being applied to nested features in CQL2 filters. [#100](https://github.com/3dcitydb/citydb-tool/issues/100)
- Fixed exporting and deleting feature types without lifespan properties, such as point clouds, failing unless
  `--validity all` was used.
- Fixed CQL2 filters on multi-valued properties by evaluating predicates per value, so `NOT`, `<>`, `IS NULL`, and
  predicates combined with `AND` or `OR` now follow CQL2 semantics instead of matching unrelated values.
- Fixed `--limit` and `--start-index` being applied to each tile separately in tiled exports. Pagination now applies
  to the whole export, and the tiles only split the selected features across files.
- Fixed global templates missing from all but the first tile file in tiled `CityJSONSeq` exports.
- Fixed CityGML imports with `--use-lod4-as-lod3` and several threads randomly keeping the original LoD3
  geometry or dropping all geometry of a feature.
- Fixed reading CityGML 2.0/1.0 `BuildingPart` elements nested within other `BuildingPart` elements.
- Fixed CQL2 property references with an undefined namespace prefix being silently resolved as if they had no prefix.
  Such references now fail with an error.
- Fixed CQL2 property references below complex attributes, addresses, or column-based properties being silently
  resolved as generic attributes.
- Fixed empty WKT geometries in CQL2 filters causing parse or database errors. They are now rejected with an error.
- Fixed backslashes being removed from CQL2 text string literals unless they start an escape sequence for a quote,
  backslash, or control character. LIKE patterns such as `'%\_%'` now match a literal underscore.
- Fixed external database adapters whose JDBC driver is placed in the `extensions` directory failing as soon as
  the connection pool creates additional physical connections. The pool no longer loads the driver by class name
  but uses a driver instance provided by the database adapter.
- Fixed log messages being lost when the JVM shuts down, for example on `Ctrl+C`, because log4j was stopped before
  running commands had finished logging.
- Fixed non-portable SQL being generated for sorting, CQL2 index access, and the CQL2 modulo operator.
- Fixed the `delete` command in preview mode not processing the last batch of features, so the preview reported
  features that were not actually checked for deletion.
- Fixed string values in logged SQL statements not being escaped, so statements containing single quotes could not
  be copied and run.

## [1.4.1] - 2026-10-26

### Changed
- Query sorting now explicitly places `NULL` values last.

### Fixed
- Fixed SQL expression and subquery filters being rendered as `IN (null)`.
- Fixed CQL2 `/` filters with integer operands incorrectly using integer division.
- Fixed CQL2 `div` filters with mixed numeric operands on PostgreSQL.
- Fixed unary minus signs being dropped from SQL filters for properties, arithmetic expressions, and functions.
- Fixed CQL2 filters containing empty string literals failing to parse.
- Fixed pagination being applied before duplicate joined query rows were reduced to distinct features.
- Fixed hit counts being limited by query pagination.
- Fixed `S_DISJOINT` and `NOT S_INTERSECTS` filters on geometry properties by avoiding an incompatible bounding-box
  prefilter.
- Fixed 3D BBOX spatial predicates on envelope properties ignoring the Z range.
- Fixed sorting by property paths with a feature type restriction ignoring the type restriction.
- Fixed duplicate export of `class`, `function`, and `usage` classifiers of generic features as generic attributes
  in CityGML exports.
- Fixed CityGML 1.0 exports containing unsupported CityGML 2.0 constructs.
- Fixed concurrent modification exceptions in `ModelWalker` during exports with LoD filters.
- Fixed import appearance options not being respected for appearances assigned to implicit geometries.
- Fixed imports failing when input directories contain unreadable files. Such files are now skipped gracefully with
  a warning.
- Fixed a regression that could cause texture imports from ZIP archives to fail.
- Fixed an incorrect log message that showed the wrong delete mode when running the delete command.

## [1.4.0] - 2026-09-02

### Changed
- Improved the performance of exporting features with implicit geometries.
- Optimized the preprocessing of implicit geometries during imports to improve performance and reduce memory usage.
- Improved the performance of resolving global appearances when reading CityGML datasets.
- Renamed the `--plugins` option to `--extensions` to cover all types of citydb-tool extensions.
- **Breaking:** Changed the `TOP_LEVEL_FEATURE` mode of the `ImplicitGeometryScope` reader option to return independent
  copies of implicit geometry objects instead of shared objects, allowing each feature to be processed independently.
- **Breaking:** Refactored and enhanced the Plugin API for the `import` and `export` commands.
- **Breaking:** Made several changes to the data model in `org.citydb.model`, including:
  - Removed the `Shareable` base class and restored parent references for implicit geometries.
  - Refactored the `PropertyMap` API for setting and accessing feature properties.
  - Replaced string-based implicit geometry references with `ImplicitGeometryReference`.

### Added
- Added the `ImplicitGeometryScope` export option to control how implicit geometries are shared between top-level
  features when exporting from the database.
  - `GLOBAL` (default): Implicit geometries are exported once and reused across all top-level features.
  - `TOP_LEVEL_FEATURE`: Implicit geometries are exported for each top-level feature and reused only within that
    feature. This mode produces self-contained features, simplifying parallel processing but substantially increasing
    export time. This was the previous default behavior.
- Added the `--skip-empty-tiles` option to the `export` command to delete empty tile files during tiled exports.
- Added support for configuring metadata properties in output files through `metadataOptions` in the JSON configuration.
- Added CityGML write options to the JSON configuration, allowing XML prefixes and schema locations to be customized.
- Added support for deep copies of all model classes.
- Added a state-preserving `prepass` to `FeatureReader` to avoid repeated processing of global appearances and
  implicit geometries.
- Added a JSON schema for plugin metadata.

### Fixed
- Fixed reference points of implicit geometries not being transformed into the target reference system during exports. [#83](https://github.com/3dcitydb/citydb-tool/issues/83)
- Fixed incorrect envelope computation for implicit geometries during database imports.
- Fixed CityGML xAL 3.0 address output to follow the examples in the CityGML 3.0 specification.
- Fixed the resolution of cross-LoD references for implicit geometries.
- Fixed the `mimeType` property not being written in CityGML exports for implicit geometries using library objects.
- Fixed input files not being closed properly during imports, preventing resource leaks.
- Fixed incorrect entry names when reading ZIP input files.
- Fixed the LoD filter not being reset between feature exports.
- Fixed an issue where duplicate property rows in query results could cause subsequent feature properties to be
  missing from exports.

## [1.3.2] - 2026-05-31

### Fixed
- Fixed a regression that prevented textures assigned to implicit geometries through global appearances from
  being imported.

## [1.3.1] - 2026-05-08

### Fixed
- Fixed the import of implicit geometries when import filters are applied.
- Fixed the import of implicit geometries and global appearances when `--import-mode` is set to `terminate`.
- Fixed an issue in the database report where properties of generic feature types were incorrectly counted as
  generic attributes.
- Fixed a concurrency issue that could lead to a `NullPointerException` when resolving global and cross-LoD geometry
  references during imports.

## [1.3.0] - 2026-03-09

### Added
- Added `ImplicitGeometryScope` reader option to control how implicit geometries are shared between top-level
  features when reading CityGML/CityJSON files.
  - `GLOBAL` (default): implicit geometries are parsed once and reused across all top-level features.
  - `TOP_LEVEL_FEATURE`: implicit geometries are resolved per top-level feature and reused only within that
    feature. This mode produces self-contained features, simplifying parallel processing. A new `ReferenceResolver`
    helper class provides convenient access to referenced objects. With this mode, the resulting top-level feature
    structure matches that of the database export. [#73](https://github.com/3dcitydb/citydb-tool/pull/73)

### Changed
- Improved error handling when writing ZIP output files.
- Improved import performance for features having many appearances.
- Improved import performance for features with deeply nested sub-features.
- Removed `TextureImageProperty` and `Reference` from the data model.
- Reworked `DatabaseAdapter` interface to simplify support for databases beyond PostgreSQL/PostGIS.

### Fixed
- Fixed an issue where the file name was not correctly retrieved from texture images provided as URLs.
- Fixed reading and importing duplicate sub-features within the same top-level feature.
- Fixed local references to library objects in CityGML exports.
- Fixed missing sub-features referenced from multiple parent features in CityGML exports.
- Fixed CityJSON export to avoid using newline-delimited `CityJSONSeq` for CityJSON version `1.0`.
- Fixed loading of database and I/O adapters as external plugins.

## [1.2.0] - 2025-12-06

### Added
- Added a Java API for querying and processing feature changes from the `feature_changelog` table and aggregating
  them into change regions.
- Added the placeholders `@file_path@`, `@file_name@`, `@content_path@`, and `@content_name@` for the `--lineage`
  option of the `import` command, allowing file and ZIP entry paths and names to be imported as feature metadata. [#70](https://github.com/3dcitydb/citydb-tool/issues/70)
- Added the `--creation-date` option to the `import` command to overwrite creation dates from the input files. [#71](https://github.com/3dcitydb/citydb-tool/pull/71)
- Added `indexMode` to the JSON configuration of the `import` and `delete` commands. [#67](https://github.com/3dcitydb/citydb-tool/issues/67)
- Added the `--compact` option to the `info` command to generate a more concise database report.
- Added methods to `PostgresqlAdapter` for retrieving the installed PostGIS and SFCGAL versions from the connected
  database.

### Changed
- Unified JSON output of the `connect` command with other commands. No JSON is generated in case of an error anymore.
- Password prompting is now only supported if a console is available. Passwords are no longer read from `stdin`.
- Generic attributes are now grouped by feature types in the database report generated by the `info` command.
- Renamed the JSON schema `connection-status.schema.json` to `connection-info.schema.json`.
- Updated `ModelObjectWriter` to support thread-safe writing of model objects to a single file or stream.
- Updated `ModelObjectReader` to support reading model objects into a list or consuming them in chunks.
- Removed the `FeatureCollection` class due to changes in `ModelObjectWriter` and `ModelObjectReader`.

### Fixed
- Fixed 2D spatial queries on `geometry_data` so they no longer fail when encountering `PolyhedralSurface` geometries.
- The CLI option `--import-mode` no longer overrides the JSON configuration even when not explicitly set on the
  command line.
- Fixed an NPE in the `info` command when changelog tracking is enabled.
- The `last_modification_date` now defaults to the current import time and is no longer tied to `creation_date`.
- CLI options for appearance or LoDs in the `export` command no longer overwrite a query in the JSON configuration.
- Fixed start scripts to respect the 8191-character command line limit on Windows.

## [1.1.0] - 2025-08-24

### Added
- Added the `connect` command to test connections to a 3DCityDB instance. This command supports optional JSON output,
  which can be written to `stdout` or a file. [#64](https://github.com/3dcitydb/citydb-tool/pull/64)
- Introduced the `info` command for generating a summary report of 3DCityDB contents. Reports can be produced in JSON
  format and written to `stdout` or a file for further processing. [#61](https://github.com/3dcitydb/citydb-tool/pull/61)
- Added support for XSLT/XPath 2.0 and 3.0 to the `citygml import` and `citygml export` commands.
- Added the `--output` option to the `index status` command, enabling the index status list to be written as JSON
  to `stdout` or a file.

### Changed
- Updated and harmonized CLI options and their descriptions.
- Texture coordinates are now processed and represented as `float` values instead of `double`.
- Replaced the hard dependency on Apache Log4j with SLF4J as the logging abstraction for all API modules. [#62](https://github.com/3dcitydb/citydb-tool/pull/62)

### Fixed
- Fixed support for time-based validity options in the JSON configuration.
- Fixed `count` methods in `SqlHelper` to generate correct SQL statements.
- Ensured operands are properly cast to `geometry` in `SpatialOperatorHelper` to prevent SQL exceptions.
- Resolved `MVStoreException: Chunk not found` errors when resolving references during imports.

## [1.0.0] - 2025-03-17

This is the initial release of citydb-tool.

[Unreleased]: https://github.com/3dcitydb/citydb-tool/compare/v2.0.0..HEAD
[2.0.0]: https://github.com/3dcitydb/citydb-tool/releases/tag/v2.0.0
[1.4.1]: https://github.com/3dcitydb/citydb-tool/releases/tag/v1.4.1
[1.4.0]: https://github.com/3dcitydb/citydb-tool/releases/tag/v1.4.0
[1.3.2]: https://github.com/3dcitydb/citydb-tool/releases/tag/v1.3.2
[1.3.1]: https://github.com/3dcitydb/citydb-tool/releases/tag/v1.3.1
[1.3.0]: https://github.com/3dcitydb/citydb-tool/releases/tag/v1.3.0
[1.2.0]: https://github.com/3dcitydb/citydb-tool/releases/tag/v1.2.0
[1.1.0]: https://github.com/3dcitydb/citydb-tool/releases/tag/v1.1.0
[1.0.0]: https://github.com/3dcitydb/citydb-tool/releases/tag/v1.0.0