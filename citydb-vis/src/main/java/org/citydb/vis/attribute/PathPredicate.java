/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.vis.attribute;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A step predicate of a property path ({@code [...]}), evaluated against
 * the exported in-memory object model rather than translated to SQL.
 * <p>
 * The semantics are modelled on the CQL2 filters of citydb-tool:
 * <ul>
 *   <li>Three-valued logic. A comparison whose operand has no value is
 *       <em>unknown</em> ({@code null}), {@code NOT unknown} stays unknown,
 *       and only {@code TRUE} keeps an object. This is why
 *       {@code NOT bldg:function = '1010'} does not match a building
 *       without any function.</li>
 *   <li>Multi-valued operands are existential: a positive comparison holds
 *       if at least one value satisfies it. {@code NOT LIKE}, {@code NOT IN}
 *       and {@code NOT BETWEEN} hold if there are values and none of them
 *       satisfies the positive form.</li>
 * </ul>
 * Supported are the binary comparisons, {@code AND} / {@code OR} /
 * {@code NOT}, {@code IS [NOT] NULL}, {@code [NOT] LIKE}, {@code [NOT] IN},
 * {@code [NOT] BETWEEN} and {@code INDEX()}. Spatial, temporal, array and
 * SQL predicates, arithmetic (including a negated property) and the
 * string functions are rejected when the projection is built.
 * <p>
 * The syntax and the name resolution are those of a filter, but the
 * evaluation is not the filter's SQL, and it differs from it in these
 * known places:
 * <ul>
 *   <li>{@code IS NULL} on a complex attribute follows the value shortcut
 *       and asks whether the value is missing; a filter asks whether the
 *       attribute itself is missing. They disagree for an attribute that
 *       exists without its value (a {@code con:height} carrying only a
 *       status).</li>
 *   <li>A string and a number are compared numerically (see
 *       {@link #compareValues}); a filter casts the literal to the type of
 *       the column and compares strings. They disagree for
 *       {@code '900' < 1000} and {@code '01000' = 1000}.</li>
 *   <li>A value that is stored but empty counts as no value. A filter lets
 *       such a NULL defeat the negated forms: with one empty and one
 *       non-matching value {@code NOT x = 'a'} holds here but not there.</li>
 *   <li>A filter is stricter about types. It rejects a comparison whose
 *       operands still differ in type after the literal was cast, where
 *       here the comparison simply does not hold. It restricts
 *       {@code BETWEEN} to numbers, where here anything comparable works.
 *       And it demands a type cast before a generic attribute is compared
 *       with a number, where here the comparison works without one,
 *       because the object model knows the stored type.</li>
 *   <li>A position counts the objects present in the exported model.
 *       Properties that only reference their target are not, so they are
 *       neither counted nor yield a value. On a feature-type step that
 *       {@link PathCompiler} could not merge into its child step, and on
 *       the feature a path starts from, the position is always 1.</li>
 * </ul>
 */
@FunctionalInterface
interface PathPredicate {
    /**
     * @param source the candidate object (feature, address or attribute)
     * @param index  1-based position of the candidate among the objects its
     *               step produced for one parent
     * @return {@code TRUE}, {@code FALSE}, or {@code null} for unknown
     */
    Boolean test(Object source, int index);

    /** The values an operand of a predicate yields for one candidate object. */
    @FunctionalInterface
    interface Operand {
        List<Object> values(Object source, int index);

        static Operand literal(Object value) {
            List<Object> values = List.of(value);
            return (source, index) -> values;
        }

        /** {@code INDEX()}: the candidate's position within its parent. */
        static Operand index() {
            return (source, index) -> List.of((long) index);
        }

        /** A property path relative to the candidate object. */
        static Operand path(CompiledPath path) {
            return (source, index) -> PathEvaluator.evaluate(path, source);
        }
    }

    enum Comparison {
        EQUAL_TO, NOT_EQUAL_TO, LESS_THAN, LESS_THAN_OR_EQUAL_TO, GREATER_THAN, GREATER_THAN_OR_EQUAL_TO;

        private boolean matches(int result) {
            return switch (this) {
                case EQUAL_TO -> result == 0;
                case NOT_EQUAL_TO -> result != 0;
                case LESS_THAN -> result < 0;
                case LESS_THAN_OR_EQUAL_TO -> result <= 0;
                case GREATER_THAN -> result > 0;
                case GREATER_THAN_OR_EQUAL_TO -> result >= 0;
            };
        }
    }

    static PathPredicate compare(Operand left, Comparison comparison, Operand right) {
        return (source, index) -> {
            List<Object> leftValues = left.values(source, index);
            List<Object> rightValues = right.values(source, index);
            if (leftValues.isEmpty() || rightValues.isEmpty()) {
                return null;
            }

            for (Object leftValue : leftValues) {
                for (Object rightValue : rightValues) {
                    Integer result = compareValues(leftValue, rightValue);
                    if (result != null && comparison.matches(result)) {
                        return true;
                    }
                }
            }

            return false;
        };
    }

    static PathPredicate and(List<PathPredicate> operands) {
        return (source, index) -> {
            // Kleene AND: FALSE dominates, otherwise unknown taints the result.
            Boolean result = true;
            for (PathPredicate operand : operands) {
                Boolean value = operand.test(source, index);
                if (Boolean.FALSE.equals(value)) {
                    return false;
                } else if (value == null) {
                    result = null;
                }
            }

            return result;
        };
    }

    static PathPredicate or(List<PathPredicate> operands) {
        return (source, index) -> {
            // Kleene OR: TRUE dominates, otherwise unknown taints the result.
            Boolean result = false;
            for (PathPredicate operand : operands) {
                Boolean value = operand.test(source, index);
                if (Boolean.TRUE.equals(value)) {
                    return true;
                } else if (value == null) {
                    result = null;
                }
            }

            return result;
        };
    }

    static PathPredicate not(PathPredicate operand) {
        return (source, index) -> {
            Boolean value = operand.test(source, index);
            return value != null ? !value : null;
        };
    }

    /**
     * {@code IS NULL} (or {@code IS NOT NULL} when negated); never unknown.
     * Holds when the operand yields nothing — for a complex attribute with
     * a value shortcut that means "no value", not "no attribute".
     */
    static PathPredicate isNull(Operand operand, boolean negate) {
        return (source, index) -> operand.values(source, index).isEmpty() != negate;
    }

    /**
     * {@code LIKE} with the CQL2 wildcards {@code %} (any sequence) and
     * {@code _} (one character); a backslash escapes the next character.
     * The pattern has to match the whole value, and only a string can
     * match.
     */
    static PathPredicate like(Operand operand, String pattern, boolean negate) {
        Pattern regex = toRegex(pattern);
        return (source, index) -> {
            List<Object> values = operand.values(source, index);
            if (values.isEmpty()) {
                return null;
            }

            boolean matches = false;
            for (Object value : values) {
                if (value instanceof String string && regex.matcher(string).matches()) {
                    matches = true;
                    break;
                }
            }

            return matches != negate;
        };
    }

    /** {@code IN}: some value of the operand equals some candidate, by the rules of {@link #compareValues}. */
    static PathPredicate in(Operand operand, List<Operand> candidates, boolean negate) {
        return (source, index) -> {
            List<Object> values = operand.values(source, index);
            if (values.isEmpty()) {
                return null;
            }

            boolean matches = false;
            search:
            for (Object value : values) {
                for (Operand candidate : candidates) {
                    for (Object candidateValue : candidate.values(source, index)) {
                        Integer result = compareValues(value, candidateValue);
                        if (result != null && result == 0) {
                            matches = true;
                            break search;
                        }
                    }
                }
            }

            return matches != negate;
        };
    }

    /**
     * {@code BETWEEN}, both bounds included. A bound is a single value in
     * every sensible expression; of a multi-valued bound the first value
     * is used.
     */
    static PathPredicate between(Operand operand, Operand lowerBound, Operand upperBound, boolean negate) {
        return (source, index) -> {
            List<Object> values = operand.values(source, index);
            List<Object> lowerValues = lowerBound.values(source, index);
            List<Object> upperValues = upperBound.values(source, index);
            if (values.isEmpty() || lowerValues.isEmpty() || upperValues.isEmpty()) {
                return null;
            }

            boolean matches = false;
            for (Object value : values) {
                Integer lower = compareValues(value, lowerValues.get(0));
                Integer upper = compareValues(value, upperValues.get(0));
                if (lower != null && upper != null && lower >= 0 && upper <= 0) {
                    matches = true;
                    break;
                }
            }

            return matches != negate;
        };
    }

    /**
     * Order two values, or return {@code null} when they cannot be compared
     * (an incomparable pair satisfies no comparison, not even {@code <>}).
     * <ul>
     *   <li>Numbers compare numerically regardless of integer / floating
     *       point, so {@code 5} equals {@code 5.0}.</li>
     *   <li>A string and a number compare numerically when the string is a
     *       number. Codes are stored as strings, so this lets
     *       {@code bldg:function = 1000} match the stored {@code '1000'}.
     *       A filter reaches that match differently — it turns the literal
     *       into a string — which is why the two disagree on ordering and
     *       on values such as {@code '01000'}.</li>
     *   <li>Strings are ordered by their UTF-16 code units, not by a
     *       collation of the database.</li>
     *   <li>Two timestamps compare as instants. A timestamp and a date
     *       compare on the calendar day the timestamp falls on in its own
     *       offset.</li>
     * </ul>
     */
    private static Integer compareValues(Object left, Object right) {
        if (left instanceof Number leftNumber && right instanceof Number rightNumber) {
            return Double.compare(leftNumber.doubleValue(), rightNumber.doubleValue());
        } else if (left instanceof String leftString && right instanceof String rightString) {
            return leftString.compareTo(rightString);
        } else if (left instanceof String string && right instanceof Number number) {
            return compareNumeric(string, number, false);
        } else if (left instanceof Number number && right instanceof String string) {
            return compareNumeric(string, number, true);
        } else if (left instanceof OffsetDateTime leftTime && right instanceof OffsetDateTime rightTime) {
            return leftTime.toInstant().compareTo(rightTime.toInstant());
        } else if (left instanceof OffsetDateTime time && right instanceof LocalDate date) {
            return time.toLocalDate().compareTo(date);
        } else if (left instanceof LocalDate date && right instanceof OffsetDateTime time) {
            return date.compareTo(time.toLocalDate());
        } else {
            return null;
        }
    }

    private static Integer compareNumeric(String string, Number number, boolean numberIsLeft) {
        try {
            int result = Double.compare(Double.parseDouble(string.trim()), number.doubleValue());
            return numberIsLeft ? -result : result;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Pattern toRegex(String pattern) {
        StringBuilder regex = new StringBuilder();
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\\' && i + 1 < pattern.length()) {
                literal.append(pattern.charAt(++i));
            } else if (c == '%' || c == '_') {
                if (!literal.isEmpty()) {
                    regex.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }

                regex.append(c == '%' ? ".*" : ".");
            } else {
                literal.append(c);
            }
        }

        if (!literal.isEmpty()) {
            regex.append(Pattern.quote(literal.toString()));
        }

        return Pattern.compile(regex.toString(), Pattern.DOTALL);
    }
}
