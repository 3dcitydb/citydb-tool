/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.query.builder.sql;

import org.citydb.database.schema.*;
import org.citydb.query.builder.QueryBuildException;
import org.citydb.query.builder.common.Type;
import org.citydb.query.filter.literal.BooleanLiteral;
import org.citydb.query.filter.literal.NumericLiteral;
import org.citydb.query.filter.literal.PropertyRef;
import org.citydb.query.filter.literal.StringLiteral;
import org.citydb.sqlbuilder.common.Expression;
import org.citydb.sqlbuilder.literal.Placeholder;
import org.citydb.sqlbuilder.literal.ScalarExpression;
import org.citydb.sqlbuilder.operation.BooleanExpression;
import org.citydb.sqlbuilder.operation.NumericExpression;
import org.citydb.sqlbuilder.operation.Operators;

import java.util.*;
import java.util.function.Supplier;

public class BuildResult {
    private final PropertyRef propertyRef;
    private String name;
    private SqlContext context;
    private Expression expression;
    private Type type;
    private List<BooleanExpression> predicates;
    private List<Expression> operands;

    private BuildResult(PropertyRef propertyRef, Expression expression, Type type) {
        this.propertyRef = propertyRef;
        this.expression = expression;
        this.type = type;
    }

    static BuildResult of(Expression expression, Type type, List<BuildResult> operands) {
        BuildResult result = new BuildResult(null, expression, type);

        if (operands != null) {
            result.predicates = new ArrayList<>(operands.size());
            result.operands = new ArrayList<>(operands.size());

            for (BuildResult operand : operands) {
                result.predicates.addAll(operand.getAndResetPredicates());
                if (operand.isSetExpression()) {
                    result.operands.add(operand.getExpression());
                }
            }
        }

        return result;
    }

    static BuildResult of(Expression expression, Type type, BuildResult... operands) {
        return of(expression, type, operands != null ? Arrays.asList(operands) : null);
    }

    static BuildResult of(Expression expression, Type type) {
        return new BuildResult(null, expression, type);
    }

    static BuildResult of(BooleanExpression expression, List<BuildResult> operands) {
        return of(expression, Type.BOOLEAN, operands);
    }

    static BuildResult of(BooleanExpression expression, BuildResult... operands) {
        return of(expression, Type.BOOLEAN, operands);
    }

    static BuildResult of(BooleanExpression expression) {
        return of(expression, Type.BOOLEAN);
    }

    static BuildResult of(PropertyRef propertyRef) {
        return new BuildResult(propertyRef, null, Type.UNDEFINED);
    }

    static BuildResult of(String name, SqlContext context) {
        BuildResult result = new BuildResult(null, null, Type.UNDEFINED);
        result.name = name;
        return result.update(context);
    }

    boolean isSetPropertyRef() {
        return propertyRef != null;
    }

    PropertyRef getPropertyRef() {
        return propertyRef;
    }

    boolean isSetExpression() {
        return expression != null;
    }

    Expression getExpression() {
        return expression;
    }

    List<Expression> getOperands() {
        return operands != null ? operands : Collections.emptyList();
    }

    Type getType() {
        return type != null ? type : Type.UNDEFINED;
    }

    void requireValue() throws QueryBuildException {
        if (!isSetExpression()) {
            throw noValue();
        }
    }

    void requireType(Type type, Supplier<String> message) throws QueryBuildException {
        requireType(EnumSet.of(type), message);
    }

    void requireType(EnumSet<Type> types, Supplier<String> message) throws QueryBuildException {
        if (type == Type.UNDEFINED && !types.contains(Type.UNDEFINED)) {
            throw noValue();
        } else if (!types.contains(type)) {
            throw new QueryBuildException(message.get());
        }
    }

    private QueryBuildException noValue() {
        return new QueryBuildException("'" + getName() + "' has no value. Use a nested property or a type cast " +
                "for generic attributes.");
    }

    BuildResult update(SqlContext context) {
        this.context = context;
        if (context != null) {
            predicates = context.getAndResetPredicates();
            if (context.getSchemaObject() instanceof ValueObject valueObject) {
                Column column = valueObject.getValue().flatMap(Value::getColumn).orElse(null);
                if (column != null) {
                    update(context.getTable().column(column.getName()), Type.of(column.getType()));
                } else if (valueObject.getName().equals(
                        org.citydb.model.property.DataType.FEATURE_PROPERTY.getName())) {
                    type = Type.FEATURE;
                } else if (valueObject.getName().equals(
                        org.citydb.model.property.DataType.IMPLICIT_GEOMETRY_PROPERTY.getName())) {
                    type = Type.IMPLICIT_GEOMETRY;
                }
            }
        }

        return this;
    }

    void cast(Type target, BuilderHelper helper) throws QueryBuildException {
        if (type != target) {
            if (type == Type.UNDEFINED
                    && context != null
                    && context.getSchemaObject() instanceof GenericAttribute attribute) {
                if (target == Type.STRING) {
                    DataType type = target.getSchemaType(helper.getSchemaMapping());
                    if (helper.matches(type.getTable(), context.getTable())) {
                        type.getValue()
                                .flatMap(Value::getColumn)
                                .ifPresent(column -> update(context.getTable().column(column.getName()),
                                        Type.of(column.getType())));
                    }
                } else {
                    throw new QueryBuildException("Cannot cast '" + attribute.getName() + "' to '" + target + "'. " +
                            "Use explicit type casts.");
                }
            }

            if (expression instanceof Placeholder placeholder) {
                Object value = placeholder.getValue()
                        .orElseThrow(() -> new QueryBuildException("No value provided for literal placeholder."));
                if (target == Type.BOOLEAN) {
                    switch (type) {
                        case INTEGER:
                        case DOUBLE:
                        case STRING:
                            update(Placeholder.of(BooleanLiteral.of(value).getValue()), Type.BOOLEAN);
                    }
                } else if (target == Type.INTEGER) {
                    NumericLiteral.of(value)
                            .filter(NumericLiteral::isInteger)
                            .ifPresent(literal -> update(Placeholder.of(literal.intValue()), Type.INTEGER));
                } else if (target == Type.DOUBLE) {
                    if (type == Type.INTEGER) {
                        type = Type.DOUBLE;
                    } else {
                        NumericLiteral.of(value)
                                .ifPresent(literal -> update(Placeholder.of(literal.doubleValue()), Type.DOUBLE));
                    }
                } else if (target == Type.STRING) {
                    update(Placeholder.of(StringLiteral.of(value).getValue()), Type.STRING);
                }
            } else if (target == Type.DOUBLE && type == Type.INTEGER) {
                type = Type.DOUBLE;
            }

            if (expression instanceof ScalarExpression scalarExpression
                    && type == Type.TIMESTAMP
                    && target == Type.DATE) {
                update(helper.getOperationHelper().toDate(scalarExpression), Type.DATE);
            }
        }
    }

    BooleanExpression build() throws QueryBuildException {
        BooleanExpression predicate;
        if (expression instanceof BooleanExpression booleanExpression) {
            predicate = booleanExpression;
        } else if (expression instanceof Placeholder placeholder
                && placeholder.getValue().orElse(null) instanceof Boolean value) {
            predicate = org.citydb.sqlbuilder.literal.BooleanLiteral.of(value);
        } else {
            throw new QueryBuildException("Failed to build '" + getName() + "' as boolean expression.");
        }

        return predicates == null || predicates.isEmpty()
                ? predicate
                : Operators.and(getAndResetPredicates()).add(predicate);
    }

    void negate() {
        if (expression instanceof NumericExpression numericExpression) {
            expression = Operators.negate(numericExpression);
        }
    }

    private void update(Expression expression, Type type) {
        this.expression = expression;
        this.type = type;
    }

    private String getName() {
        if (propertyRef != null) {
            return propertyRef.last().getName().toString();
        } else if (name != null) {
            return name;
        } else if (context != null) {
            return context.getName().toString();
        } else if (expression instanceof Placeholder placeholder
                && placeholder.getValue().isPresent()) {
            return placeholder.getValue().get().getClass().getSimpleName();
        } else if (expression != null) {
            return expression.getClass().getSimpleName();
        } else {
            return "";
        }
    }

    List<BooleanExpression> getAndResetPredicates() {
        List<BooleanExpression> predicates = this.predicates != null
                ? this.predicates
                : Collections.emptyList();
        this.predicates = null;
        return predicates;
    }
}
