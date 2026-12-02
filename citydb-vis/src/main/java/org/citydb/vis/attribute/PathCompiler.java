/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.attribute;

import org.citydb.database.schema.Column;
import org.citydb.database.schema.DataType;
import org.citydb.database.schema.FeatureType;
import org.citydb.database.schema.GenericAttribute;
import org.citydb.database.schema.Property;
import org.citydb.database.schema.RelationType;
import org.citydb.database.schema.SchemaMapping;
import org.citydb.database.schema.SchemaObject;
import org.citydb.database.schema.SimpleType;
import org.citydb.database.schema.Table;
import org.citydb.database.schema.Value;
import org.citydb.database.schema.ValueObject;
import org.citydb.model.address.Address;
import org.citydb.model.appearance.Appearance;
import org.citydb.model.appearance.SurfaceData;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.feature.Feature;
import org.citydb.model.property.Attribute;
import org.citydb.model.property.GeometryProperty;
import org.citydb.model.property.ImplicitGeometryProperty;
import org.citydb.query.builder.schema.Node;
import org.citydb.query.builder.schema.SchemaPathBuilder;
import org.citydb.query.builder.schema.SchemaPathException;
import org.citydb.query.filter.common.Expression;
import org.citydb.query.filter.common.Predicate;
import org.citydb.query.filter.common.Sign;
import org.citydb.query.filter.function.Function;
import org.citydb.query.filter.function.FunctionName;
import org.citydb.query.filter.literal.BooleanLiteral;
import org.citydb.query.filter.literal.DateLiteral;
import org.citydb.query.filter.literal.Literal;
import org.citydb.query.filter.literal.NumericLiteral;
import org.citydb.query.filter.literal.PropertyRef;
import org.citydb.query.filter.literal.StringLiteral;
import org.citydb.query.filter.literal.TimestampLiteral;
import org.citydb.query.filter.operation.Between;
import org.citydb.query.filter.operation.BinaryBooleanPredicate;
import org.citydb.query.filter.operation.BinaryComparisonPredicate;
import org.citydb.query.filter.operation.BooleanExpression;
import org.citydb.query.filter.operation.BooleanOperator;
import org.citydb.query.filter.operation.ComparisonOperator;
import org.citydb.query.filter.operation.In;
import org.citydb.query.filter.operation.IsNull;
import org.citydb.query.filter.operation.Like;
import org.citydb.query.filter.operation.Not;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles a CQL2 property reference into {@link CompiledPath}s, one per
 * feature type the reference resolves for.
 * <p>
 * Name resolution is delegated to {@link SchemaPathBuilder}, the same
 * component the CQL2 filters use, so a path resolves as it does in
 * a {@code --filter}: namespace aliases, unprefixed names, the generic
 * attribute fallback, feature-type steps, {@code ::type} casts and the
 * value shortcut (for example {@code con:height} selecting
 * {@code con:height.con:value}) all behave identically. That holds for
 * how a path is resolved; how its predicates are then evaluated differs
 * from a filter in a few places, listed at {@link PathPredicate}. The resulting
 * schema path says where a value lives in the database; this class
 * translates it into steps over the exported object model:
 * <ul>
 *   <li>a property or generic attribute reached through a join becomes a
 *       {@link CompiledPath.Kind#CHILD} step;</li>
 *   <li>a property with a column of its own is a column of the row already
 *       reached, or of a row joined one-to-one that the object model folds
 *       into it, and becomes a {@link CompiledPath.Kind#COLUMN} step;</li>
 *   <li>a feature type becomes a type filter, merged into the preceding
 *       child step where possible so {@code INDEX()} counts among the
 *       children of that type; so does a kind of surface data. The type a
 *       property declares as its target filters nothing and is left out;</li>
 *   <li>data types are implicit in the object model and are dropped.</li>
 * </ul>
 * A relation that only references its target leads to an object of which
 * nothing but the object id is known; anything else selected on it, and a
 * type step narrowing it, is rejected.
 * <p>
 * What a path may select is decided by the column it ends on, not by the
 * table that column is in: a boolean, integer, double, string or timestamp
 * column fits a table cell and so does an array of them, written as text;
 * a geometry does not and is rejected. A path may still end on the
 * property that holds a geometry, an implicit geometry or an appearance,
 * as it may end on a sub-feature; such a path yields objects, which can be
 * counted.
 * <p>
 * A filter resolves a path against the single common supertype of the
 * requested feature types. An export writes one attribute table for
 * features of many types, so here every concrete feature type is tried
 * and a mapping simply stays empty for the types it does not apply to.
 * <p>
 * Used once, single-threaded, while the projection is built.
 */
final class PathCompiler {
    private final SchemaMapping schemaMapping;
    private final SchemaPathBuilder pathBuilder;
    private final Map<FeatureType, Set<Name>> subTypes = new HashMap<>();

    PathCompiler(SchemaMapping schemaMapping) {
        this.schemaMapping = schemaMapping;
        pathBuilder = SchemaPathBuilder.of(schemaMapping);
    }

    /**
     * Where a path currently stands in the object model, which decides how
     * a column is read.
     */
    private enum Context {
        FEATURE(Feature.class),
        ADDRESS(Address.class),
        ATTRIBUTE(Attribute.class),
        APPEARANCE(Appearance.class),
        SURFACE_DATA(SurfaceData.class),
        GEOMETRY(GeometryProperty.class),
        // An implicit geometry is only reached through the property that
        // holds it, and the path stays on that property.
        IMPLICIT_GEOMETRY(ImplicitGeometryProperty.class),
        // A feature that is only referenced: all that is known of it is
        // its object id.
        REFERENCE(PathEvaluator.FeatureReference.class);

        private final Class<?> type;

        Context(Class<?> type) {
            this.type = type;
        }
    }

    /**
     * Compile {@code propertyRef} for every concrete feature type.
     *
     * @return the compiled path per feature type name; never empty
     * @throws IllegalArgumentException if the reference resolves for no
     *                                  feature type, or uses a construct
     *                                  that cannot be evaluated in memory
     */
    Map<Name, CompiledPath> compile(PropertyRef propertyRef) {
        Map<Name, CompiledPath> paths = new HashMap<>();
        String failure = null;
        for (FeatureType featureType : schemaMapping.getFeatureTypes()) {
            if (featureType == FeatureType.UNDEFINED
                    || featureType.isAbstract()
                    || featureType.getTable() != Table.FEATURE) {
                continue;
            }

            try {
                Node root = pathBuilder.build(propertyRef, featureType, true);
                paths.put(featureType.getName(), compileChain(root, Context.FEATURE, true));
            } catch (SchemaPathException e) {
                // Does not resolve for this feature type; the mapping simply
                // does not apply to it.
                if (failure == null) {
                    failure = e.getMessage();
                }
            }
        }

        if (paths.isEmpty()) {
            // The reason is passed on as the schema path builder gave it for
            // the first feature type tried. It tells an undefined namespace
            // alias or an invalid type cast from a misspelt name; for the
            // latter the feature type it mentions is just that first one.
            throw new IllegalArgumentException("the property path cannot be resolved for any feature type" +
                    (failure != null ? " (for example: " + failure + ")" : "") + ".");
        }

        return paths;
    }

    /**
     * Translate a schema path into steps. {@code first} is the node the
     * path starts from — the feature type for a mapping, or a copy of the
     * step a predicate is attached to — and stands for the object the
     * evaluation starts on, so it produces no step of its own (apart from
     * a step carrying the condition written on the starting feature type).
     */
    private CompiledPath compileChain(Node first, Context context, boolean isRoot) throws SchemaPathException {
        List<CompiledPath.Step> steps = new ArrayList<>();
        if (isRoot && first.getPredicate().isPresent()) {
            // A path may start with the feature type name and a condition,
            // as in bldg:Building[bldg:roofType = '1000'].con:height.
            steps.add(CompiledPath.Step.self(compilePredicate(first, context)));
        }

        Node last = first;
        Node node = first;
        while ((node = node.getChild().orElse(null)) != null) {
            SchemaObject object = node.getSchemaObject();
            if (object instanceof FeatureType featureType) {
                context = compileFeatureType(featureType, node, steps);
            } else if (object instanceof DataType) {
                // Data types are implicit in the object model; only a
                // condition written on an explicit data type step remains.
                attachPredicate(steps, compilePredicate(node, context));
            } else if (object instanceof Property property) {
                context = compileProperty(property, node, context, steps);
            } else if (object instanceof GenericAttribute attribute) {
                if (context == Context.REFERENCE) {
                    throw onlyObjectId(node);
                }

                context = getContext(attribute.getType().map(DataType::getName).orElse(null), null);
                steps.add(CompiledPath.Step.child(attribute.getName(), getTargetTypes(attribute),
                        compilePredicate(node, context)));
            } else {
                // The geometry a geometry property holds, appended as the
                // value of a path that ends on the property. It is not a
                // value here: the path ends on the property itself.
                continue;
            }

            last = node;
        }

        // SchemaPathBuilder has appended the value property / data type of
        // the last step, so the last node names the column to read — unless
        // the path already ends on a column step.
        Column column = getColumn(last.getSchemaObject());
        if (column != null && (steps.isEmpty()
                || steps.get(steps.size() - 1).kind() != CompiledPath.Kind.COLUMN)) {
            steps.add(columnStep(column, context, last));
        }

        boolean autoDetectValue = column == null && last.getSchemaObject() instanceof GenericAttribute;
        return new CompiledPath(steps, autoDetectValue);
    }

    private Context compileFeatureType(FeatureType featureType, Node node, List<CompiledPath.Step> steps)
            throws SchemaPathException {
        // An address, appearance or implicit-geometry property is followed
        // straight to its object, which has no subtypes to filter by.
        Context context = switch (featureType.getTable()) {
            case FEATURE -> Context.FEATURE;
            case SURFACE_DATA -> Context.SURFACE_DATA;
            case ADDRESS -> Context.ADDRESS;
            case APPEARANCE -> Context.APPEARANCE;
            case IMPLICIT_GEOMETRY -> Context.IMPLICIT_GEOMETRY;
            default -> throw new IllegalArgumentException("'" + node + "' cannot be used in an attribute " +
                    "expression.");
        };

        // The type the property that leads here declares as its target
        // filters nothing, whether it was written or appended by the
        // schema path builder. Leaving it out matters for a feature that
        // is only referenced: its type is not known, so no filter keeps it.
        SchemaObject holder = getHolder(node);
        boolean isDeclaredTarget = holder instanceof Property property
                ? property.getTargetFeature().orElse(null) == featureType
                : holder instanceof GenericAttribute && featureType == getGenericTarget();

        if (holder instanceof Property property
                && property.getRelationType().orElse(null) == RelationType.RELATES) {
            if (!isDeclaredTarget) {
                throw new IllegalArgumentException("'" + node + "' narrows the features that '" + property +
                        "' refers to. A feature that is only referenced is not part of the exported feature, " +
                        "so its type is not known; remove the type step.");
            }

            attachPredicate(steps, compilePredicate(node, Context.REFERENCE));
            return Context.REFERENCE;
        }

        if (isDeclaredTarget || (context != Context.FEATURE && context != Context.SURFACE_DATA)) {
            attachPredicate(steps, compilePredicate(node, context));
            return context;
        }

        Set<Name> featureTypes = getSubTypes(featureType);
        PathPredicate predicate = compilePredicate(node, context);

        // Merge the type filter into the child step that reached the
        // features, so a position in the predicate counts among the
        // children of this type (core:boundary.con:RoofSurface[2] is the
        // second roof surface, not the second boundary).
        CompiledPath.Step previous = steps.isEmpty() ? null : steps.get(steps.size() - 1);
        if (previous != null
                && previous.kind() == CompiledPath.Kind.CHILD
                && previous.featureTypes() == null
                && previous.predicate() == null) {
            steps.set(steps.size() - 1, CompiledPath.Step.child(previous.name(), featureTypes, predicate));
        } else {
            steps.add(CompiledPath.Step.featureType(featureTypes, predicate));
        }

        return context;
    }

    private Context compileProperty(Property property, Node node, Context context, List<CompiledPath.Step> steps)
            throws SchemaPathException {
        Name type = property.getType().map(DataType::getName).orElse(null);
        if (property.getTargetGeometry().isPresent()
                && !org.citydb.model.property.DataType.GEOMETRY_PROPERTY.getName().equals(type)) {
            // A geometry joined straight to the row, such as the prototype
            // of an implicit geometry: there is no property row with
            // columns of its own to stay on.
            throw new IllegalArgumentException("'" + node + "' is a geometry and cannot be used in an " +
                    "attribute expression.");
        }

        boolean hasOwnColumn = property.getValue().flatMap(Value::getColumn).isPresent();
        if (context == Context.REFERENCE && !hasOwnColumn) {
            throw onlyObjectId(node);
        } else if ((property.getJoin().isPresent() || property.getJoinTable().isPresent()) && !hasOwnColumn) {
            // Stored in a row of its own: a child property in the object
            // model. If the path goes on into a feature or address target,
            // the feature type node that follows switches the context.
            context = getContext(type, property.getTargetFeature().orElse(null));
            steps.add(CompiledPath.Step.child(property.getName(), null, compilePredicate(node, context)));
        } else {
            // Stored as a column of the row already reached, or of a row
            // joined one-to-one that the object model folds into it (the
            // image of a texture).
            Column column = getColumn(property);
            if (column != null) {
                steps.add(columnStep(column, context, node));
            }

            attachPredicate(steps, compilePredicate(node, context));
        }

        return context;
    }

    /**
     * Where a path stands after the child step for a property of the data
     * type {@code type} (nullable) with the target {@code target}
     * (nullable). Geometry and implicit-geometry properties keep the path
     * on themselves; for a feature or address target the feature type node
     * that follows switches the context.
     */
    private Context getContext(Name type, FeatureType target) {
        if (org.citydb.model.property.DataType.GEOMETRY_PROPERTY.getName().equals(type)) {
            return Context.GEOMETRY;
        } else if (org.citydb.model.property.DataType.IMPLICIT_GEOMETRY_PROPERTY.getName().equals(type)) {
            return Context.IMPLICIT_GEOMETRY;
        } else if (target != null && target.getTable() == Table.APPEARANCE) {
            return Context.APPEARANCE;
        } else if (target != null && target.getTable() == Table.SURFACE_DATA) {
            return Context.SURFACE_DATA;
        } else {
            return Context.ATTRIBUTE;
        }
    }

    private CompiledPath.Step columnStep(Column column, Context context, Node node) {
        // The simple types are the scalars and arrays of them, which are
        // written as text; what remains are the geometry types.
        if (!(column.getType() instanceof SimpleType)) {
            throw new IllegalArgumentException("'" + node + "' is stored in the column '" + column.getName() +
                    "' of type '" + column.getType().getIdentifier() + "' and cannot be used in an attribute " +
                    "expression. Only boolean, integer, double, string and timestamp values, and arrays of " +
                    "them, can be written to an attribute table.");
        } else if (!ColumnAccessor.isSupported(context.type, column.getName())) {
            if (context == Context.REFERENCE) {
                throw onlyObjectId(node);
            }

            throw new IllegalArgumentException("'" + node + "' is stored in the column '" + column.getName() +
                    "', which cannot be used in an attribute expression.");
        }

        return CompiledPath.Step.column(column.getName());
    }

    /**
     * Attach a predicate whose node produces no step that could carry it
     * (a data type, an address, a column): to the child step before it if
     * that one has no predicate yet, otherwise as a step that only filters.
     */
    private void attachPredicate(List<CompiledPath.Step> steps, PathPredicate predicate) {
        if (predicate == null) {
            return;
        }

        CompiledPath.Step previous = steps.isEmpty() ? null : steps.get(steps.size() - 1);
        if (previous != null
                && previous.kind() == CompiledPath.Kind.CHILD
                && previous.predicate() == null) {
            steps.set(steps.size() - 1, CompiledPath.Step.child(previous.name(), previous.featureTypes(), predicate));
        } else {
            steps.add(CompiledPath.Step.self(predicate));
        }
    }

    private IllegalArgumentException onlyObjectId(Node node) {
        return new IllegalArgumentException("'" + node + "' belongs to a feature that is only referenced and " +
                "is not part of the exported feature. Only its core:objectId can be selected.");
    }

    /**
     * The property or generic attribute that leads to the objects a
     * feature type step filters: the nearest one before it. {@code null}
     * for a type step on the feature the path starts from.
     */
    private SchemaObject getHolder(Node node) {
        Node parent = node;
        while ((parent = parent.getParent().orElse(null)) != null) {
            SchemaObject object = parent.getSchemaObject();
            if (object instanceof Property || object instanceof GenericAttribute) {
                return object;
            }
        }

        return null;
    }

    /** The target the CQL2 filters assume for a generic feature property. */
    private FeatureType getGenericTarget() {
        return schemaMapping.getFeatureType(Name.of("AbstractCityObject", Namespaces.CORE));
    }

    private Column getColumn(SchemaObject object) {
        Value value = null;
        if (object instanceof Property property) {
            value = property.getValue().orElse(null);
            if (value == null) {
                value = property.getType().flatMap(DataType::getValue).orElse(null);
            }
        } else if (object instanceof ValueObject valueObject) {
            value = valueObject.getValue().orElse(null);
        }

        return value != null
                ? value.getColumn().orElse(null)
                : null;
    }

    /**
     * The type filter of a generic attribute: any feature if it is cast to
     * a feature property, otherwise none. The cast {@code ::feature}
     * selects generic attributes that hold a feature; without the filter
     * an ordinary attribute of the same name would pass as one.
     */
    private Set<Name> getTargetTypes(GenericAttribute attribute) {
        Name type = attribute.getType().map(DataType::getName).orElse(null);
        return org.citydb.model.property.DataType.FEATURE_PROPERTY.getName().equals(type)
                ? CompiledPath.ANY_FEATURE
                : null;
    }

    private Set<Name> getSubTypes(FeatureType featureType) {
        return subTypes.computeIfAbsent(featureType, type -> {
            Set<Name> names = new HashSet<>();
            for (FeatureType candidate : schemaMapping.getFeatureTypes()) {
                if (candidate != FeatureType.UNDEFINED && candidate.isSameOrSubTypeOf(type)) {
                    names.add(candidate.getName());
                }
            }

            return names;
        });
    }

    // ---- predicates ----

    /** Compile the predicate attached to {@code node}; {@code null} if it has none. */
    private PathPredicate compilePredicate(Node node, Context context) throws SchemaPathException {
        Predicate predicate = node.getPredicate().orElse(null);
        return predicate != null
                ? compilePredicate(predicate, node, context)
                : null;
    }

    private PathPredicate compilePredicate(Predicate predicate, Node step, Context context)
            throws SchemaPathException {
        if (predicate instanceof BinaryComparisonPredicate comparison) {
            return PathPredicate.compare(
                    compileOperand(comparison.getLeftOperand(), step, context),
                    toComparison(comparison.getOperator()),
                    compileOperand(comparison.getRightOperand(), step, context));
        } else if (predicate instanceof BinaryBooleanPredicate bool) {
            List<PathPredicate> operands = new ArrayList<>();
            for (BooleanExpression operand : bool.getOperands()) {
                operands.add(compileBoolean(operand, step, context));
            }

            return bool.getOperator() == BooleanOperator.OR
                    ? PathPredicate.or(operands)
                    : PathPredicate.and(operands);
        } else if (predicate instanceof Not not) {
            return PathPredicate.not(compileBoolean(not.getOperand(), step, context));
        } else if (predicate instanceof IsNull isNull) {
            return PathPredicate.isNull(compileOperand(isNull.getOperand(), step, context),
                    isNull.getOperator() == ComparisonOperator.IS_NOT_NULL);
        } else if (predicate instanceof Like like) {
            if (!(like.getPattern() instanceof StringLiteral pattern)) {
                throw unsupported("a LIKE pattern that is not a string literal");
            }

            return PathPredicate.like(compileOperand(like.getOperand(), step, context), pattern.getValue(),
                    like.getOperator() == ComparisonOperator.NOT_LIKE);
        } else if (predicate instanceof In in) {
            List<PathPredicate.Operand> values = new ArrayList<>();
            for (Expression value : in.getValues()) {
                values.add(compileOperand(value, step, context));
            }

            return PathPredicate.in(compileOperand(in.getOperand(), step, context), values,
                    in.getOperator() == ComparisonOperator.NOT_IN);
        } else if (predicate instanceof Between between) {
            return PathPredicate.between(
                    compileOperand(between.getOperand(), step, context),
                    compileOperand(between.getLowerBound(), step, context),
                    compileOperand(between.getUpperBound(), step, context),
                    between.getOperator() == ComparisonOperator.NOT_BETWEEN);
        } else {
            throw unsupported("the predicate " + predicate.getClass().getSimpleName());
        }
    }

    private PathPredicate compileBoolean(BooleanExpression expression, Node step, Context context)
            throws SchemaPathException {
        if (expression instanceof Predicate predicate) {
            return compilePredicate(predicate, step, context);
        } else if (expression instanceof BooleanLiteral literal) {
            boolean value = literal.getValue();
            return (source, index) -> value;
        } else {
            throw unsupported("the boolean expression " + expression.getClass().getSimpleName());
        }
    }

    private PathPredicate.Operand compileOperand(Expression expression, Node step, Context context)
            throws SchemaPathException {
        if (expression instanceof PropertyRef propertyRef) {
            if (propertyRef.getSign() == Sign.MINUS) {
                throw unsupported("a negated property");
            }

            // Resolved relative to the step the predicate is attached to,
            // as the CQL2 filters do.
            Node first = pathBuilder.build(propertyRef, step, true);
            return PathPredicate.Operand.path(compileChain(first, context, false));
        } else if (expression instanceof Function function) {
            if (function.getName() != FunctionName.INDEX) {
                throw unsupported("the function " + function.getName().getTextToken());
            }

            return PathPredicate.Operand.index();
        } else if (expression instanceof BooleanLiteral literal) {
            // The database has no boolean value column; a boolean attribute
            // is stored as 1 or 0.
            return PathPredicate.Operand.literal(literal.getValue() ? 1L : 0L);
        } else if (expression instanceof NumericLiteral
                || expression instanceof StringLiteral
                || expression instanceof TimestampLiteral
                || expression instanceof DateLiteral) {
            return PathPredicate.Operand.literal(((Literal<?>) expression).getValue());
        } else {
            throw unsupported("the expression " + expression.getClass().getSimpleName());
        }
    }

    private PathPredicate.Comparison toComparison(ComparisonOperator operator) {
        return switch (operator) {
            case EQUAL_TO -> PathPredicate.Comparison.EQUAL_TO;
            case NOT_EQUAL_TO -> PathPredicate.Comparison.NOT_EQUAL_TO;
            case LESS_THAN -> PathPredicate.Comparison.LESS_THAN;
            case LESS_THAN_OR_EQUAL_TO -> PathPredicate.Comparison.LESS_THAN_OR_EQUAL_TO;
            case GREATER_THAN -> PathPredicate.Comparison.GREATER_THAN;
            case GREATER_THAN_OR_EQUAL_TO -> PathPredicate.Comparison.GREATER_THAN_OR_EQUAL_TO;
            default -> throw unsupported("the operator " + operator);
        };
    }

    private IllegalArgumentException unsupported(String what) {
        return new IllegalArgumentException("a step predicate uses " + what + ", which is not supported in " +
                "attribute expressions. Supported are comparisons, AND/OR/NOT, IS [NOT] NULL, [NOT] LIKE, " +
                "[NOT] IN, [NOT] BETWEEN and INDEX().");
    }
}
