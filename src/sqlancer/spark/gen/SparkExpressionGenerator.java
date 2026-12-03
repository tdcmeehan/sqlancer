package sqlancer.spark.gen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import sqlancer.Randomly;
import sqlancer.common.ast.BinaryOperatorNode.Operator;
import sqlancer.common.ast.newast.NewOrderingTerm.Ordering;
import sqlancer.common.gen.EETGenerator;
import sqlancer.common.gen.NoRECGenerator;
import sqlancer.common.gen.TLPWhereGenerator;
import sqlancer.common.gen.TypedExpressionGenerator;
import sqlancer.common.oracle.EETTransformer;
import sqlancer.common.schema.AbstractTables;
import sqlancer.spark.SparkGlobalState;
import sqlancer.spark.SparkSchema.SparkColumn;
import sqlancer.spark.SparkSchema.SparkDataType;
import sqlancer.spark.SparkSchema.SparkTable;
import sqlancer.spark.SparkToStringVisitor;
import sqlancer.spark.ast.SparkAlias;
import sqlancer.spark.ast.SparkAliasedTableReference;
import sqlancer.spark.ast.SparkBetweenOperation;
import sqlancer.spark.ast.SparkBinaryOperation;
import sqlancer.spark.ast.SparkCaseWhen;
import sqlancer.spark.ast.SparkCastOperation;
import sqlancer.spark.ast.SparkColumnReference;
import sqlancer.spark.ast.SparkConstant;
import sqlancer.spark.ast.SparkDerivedTable;
import sqlancer.spark.ast.SparkDistinctArgument;
import sqlancer.spark.ast.SparkExists;
import sqlancer.spark.ast.SparkExpression;
import sqlancer.spark.ast.SparkFunction;
import sqlancer.spark.ast.SparkInOperation;
import sqlancer.spark.ast.SparkInSubquery;
import sqlancer.spark.ast.SparkJoin;
import sqlancer.spark.ast.SparkJoin.JoinType;
import sqlancer.spark.ast.SparkOrderingTerm;
import sqlancer.spark.ast.SparkPostfixText;
import sqlancer.spark.ast.SparkScalarSubquery;
import sqlancer.spark.ast.SparkSelect;
import sqlancer.spark.ast.SparkSelect.Grouping;
import sqlancer.spark.ast.SparkSetOperation;
import sqlancer.spark.ast.SparkSetOperation.SetOperator;
import sqlancer.spark.ast.SparkUnaryPostfixOperation;
import sqlancer.spark.ast.SparkUnaryPrefixOperation;
import sqlancer.spark.ast.SparkWindowFunction;
import sqlancer.spark.oracle.SparkEETTransformer;

/**
 * A typed expression generator for Spark SQL. Each expression has one of the types of {@link SparkDataType}, and the
 * operands of an operator have the types that the operator takes, so that queries fail less and reach the optimizer. It
 * also builds the FROM clause of a query: comma joins, explicit joins of every type, self joins, and derived tables,
 * including set operations and LIMIT; and predicates with correlated and uncorrelated subqueries.
 */
public class SparkExpressionGenerator extends TypedExpressionGenerator<SparkExpression, SparkColumn, SparkDataType>
        implements TLPWhereGenerator<SparkSelect, SparkJoin, SparkExpression, SparkTable, SparkColumn>,
        NoRECGenerator<SparkSelect, SparkJoin, SparkExpression, SparkTable, SparkColumn>,
        EETGenerator<SparkSelect, SparkJoin, SparkExpression, SparkTable, SparkColumn> {

    private static final int MAX_SUBQUERY_DEPTH = 2;

    private final SparkGlobalState globalState;
    private final Map<SparkExpression, SparkDataType> types = new IdentityHashMap<>();
    private List<SparkExpression> fromItems = new ArrayList<>();
    private List<SparkJoin> joins = new ArrayList<>();
    // The columns of the tables of each FROM item, for predicates across them.
    private List<List<SparkColumn>> itemColumns = new ArrayList<>();
    // The columns of the query being generated, without those of the queries around it: what a subquery of it
    // may correlate to. Spark resolves an outer reference only in the query directly around a subquery.
    private List<SparkColumn> localColumns = new ArrayList<>();
    private int aliasCounter;
    private int subqueryDepth;
    // Whether the next aggregate that aggregate() makes is of the DISTINCT values of its argument.
    private boolean distinctArgument;
    // Whether the expression being generated is a condition: a WHERE, ON or HAVING, or an operand of AND, OR or
    // NOT in one. With --subqueries-in-conditions, EXISTS, IN and scalar subqueries are generated only there.
    private boolean inCondition;

    public SparkExpressionGenerator(SparkGlobalState globalState) {
        this.globalState = globalState;
    }

    // ----- types

    public SparkDataType getType(SparkExpression expr) {
        if (expr instanceof SparkColumnReference) {
            return ((SparkColumnReference) expr).getColumn().getType();
        }
        return types.get(expr);
    }

    public SparkExpression typed(SparkExpression expr, SparkDataType type) {
        types.put(expr, type);
        return expr;
    }

    @Override
    protected SparkDataType getRandomType() {
        if (!columns.isEmpty() && Randomly.getBoolean()) {
            return Randomly.fromList(columns).getType();
        }
        return SparkDataType.getRandomColumnType();
    }

    @Override
    protected boolean canGenerateColumnOfType(SparkDataType type) {
        return columns.stream().anyMatch(c -> c.getType() == type);
    }

    @Override
    protected SparkExpression generateColumn(SparkDataType type) {
        List<SparkColumn> candidates = columns.stream().filter(c -> c.getType() == type).collect(Collectors.toList());
        return new SparkColumnReference(Randomly.fromList(candidates));
    }

    // ----- constants: small domains, so that equal values and NULLs meet often

    @Override
    public SparkExpression generateConstant(SparkDataType type) {
        if (Randomly.getBooleanWithRatherLowProbability()) {
            // A NULL of the type: an untyped NULL is VOID, which a CASE condition, for one, refuses.
            return typed(SparkConstant.createTypedLiteral("CAST(NULL AS " + type.getSqlName() + ")"), type);
        }
        return typed(generateNonNullConstant(type), type);
    }

    public static SparkConstant generateNonNullConstant(SparkDataType type) {
        switch (type) {
        case INTEGER:
            return SparkConstant.createIntConstant(smallInteger());
        case BIGINT:
            return SparkConstant.createTypedLiteral(smallInteger() + "L");
        case DOUBLE:
            return SparkConstant.createTypedLiteral(
                    Randomly.fromOptions("0.0D", "-0.0D", "1.5D", "-2.25D", "3.0D", "0.1D", "100.0D", "-1.0D"));
        case DECIMAL:
            return SparkConstant.createTypedLiteral(
                    "CAST(" + Randomly.fromOptions("0.00", "1.25", "-1.25", "2.50", "3.00", "-0.01", "10.75", "1.00")
                            + " AS DECIMAL(10,2))");
        case STRING:
            return SparkConstant.createStringConstant(Randomly.fromOptions("", "a", "b", "A", "ab", "ba", " a", "b%"));
        case BOOLEAN:
            return SparkConstant.createBooleanConstant(Randomly.getBoolean());
        case DATE:
            return SparkConstant.createTypedLiteral("DATE '2024-01-0" + Randomly.fromOptions(1, 2, 3, 4) + "'");
        case TIMESTAMP:
            return SparkConstant.createTypedLiteral("TIMESTAMP '2024-01-0" + Randomly.fromOptions(1, 2, 3) + " 00:00:0"
                    + Randomly.fromOptions(0, 1, 2) + "'");
        default:
            throw new AssertionError(type);
        }
    }

    private static long smallInteger() {
        if (Randomly.getBooleanWithSmallProbability()) {
            return Randomly.fromOptions(-1000L, 1000L, 2147483647L, -2147483648L);
        }
        return Randomly.fromOptions(-2L, -1L, 0L, 1L, 1L, 2L, 2L, 3L, 4L, 5L);
    }

    // ----- expressions

    @Override
    protected SparkExpression generateExpression(SparkDataType type, int depth) {
        if (depth >= globalState.getOptions().getMaxExpressionDepth() - subqueryDepth
                || Randomly.getBooleanWithRatherLowProbability()) {
            return generateLeafNode(type);
        }
        if (allowAggregates && Randomly.getBooleanWithRatherLowProbability()) {
            SparkExpression aggregate = generateAggregate(type, depth);
            if (aggregate != null) {
                return aggregate;
            }
        }
        switch (type) {
        case BOOLEAN:
            return typed(generateBooleanNode(depth), type);
        case INTEGER:
        case BIGINT:
        case DECIMAL:
        case DOUBLE:
            return typed(generateNumericNode(type, depth), type);
        case STRING:
            return typed(generateStringNode(depth), type);
        case DATE:
        case TIMESTAMP:
            return typed(generateTemporalNode(type, depth), type);
        default:
            throw new AssertionError(type);
        }
    }

    private enum BooleanNode {
        COMPARISON, CROSS_COMPARISON, AND, OR, NOT, IS_NULL, BETWEEN, IN_LIST, LIKE, EXISTS, IN_SUBQUERY,
        SCALAR_SUBQUERY_COMPARISON, CASE, COALESCE, FACTORED_OR, CAST_COMPARISON, NULL_BRANCH
    }

    private SparkExpression generateBooleanNode(int depth) {
        boolean condition = inCondition;
        try {
            return generateBooleanNode(depth, condition);
        } finally {
            inCondition = condition;
        }
    }

    private boolean subqueriesAllowed() {
        return !globalState.getDbmsSpecificOptions().subqueriesInConditions || inCondition;
    }

    private SparkExpression generateBooleanNode(int depth, boolean condition) {
        List<BooleanNode> options = new ArrayList<>(Arrays.asList(BooleanNode.values()));
        if (subqueryDepth >= MAX_SUBQUERY_DEPTH || globalState.getSchema().getDatabaseTables().isEmpty()
                || !subqueriesAllowed()) {
            options.remove(BooleanNode.EXISTS);
            options.remove(BooleanNode.IN_SUBQUERY);
            options.remove(BooleanNode.SCALAR_SUBQUERY_COMPARISON);
        } else if (globalState.getDbmsSpecificOptions().subqueryWeight > 0) {
            for (int i = 0; i < globalState.getDbmsSpecificOptions().subqueryWeight; i++) {
                options.add(BooleanNode.EXISTS);
                options.add(BooleanNode.IN_SUBQUERY);
                options.add(BooleanNode.SCALAR_SUBQUERY_COMPARISON);
            }
        }
        options.add(BooleanNode.COMPARISON);
        options.add(BooleanNode.CROSS_COMPARISON);
        options.add(BooleanNode.AND);
        options.add(BooleanNode.OR);
        BooleanNode node = Randomly.fromList(options);
        // The operands of AND, OR and NOT are conditions when the node is one; no other operand is.
        inCondition = condition && (node == BooleanNode.AND || node == BooleanNode.OR || node == BooleanNode.NOT
                || node == BooleanNode.FACTORED_OR);
        SparkDataType operandType;
        switch (node) {
        case COMPARISON:
            operandType = getRandomType();
            return new SparkBinaryOperation(generateExpression(operandType, depth + 1),
                    generateExpression(operandType, depth + 1), SparkBinaryComparisonOperator.getRandom());
        case CROSS_COMPARISON:
            return generateCrossComparison(depth);
        case AND:
            return new SparkBinaryOperation(generateExpression(SparkDataType.BOOLEAN, depth + 1),
                    generateExpression(SparkDataType.BOOLEAN, depth + 1), SparkBinaryLogicalOperator.AND);
        case OR:
            return new SparkBinaryOperation(generateExpression(SparkDataType.BOOLEAN, depth + 1),
                    generateExpression(SparkDataType.BOOLEAN, depth + 1), SparkBinaryLogicalOperator.OR);
        case NOT:
            return new SparkUnaryPrefixOperation(generateExpression(SparkDataType.BOOLEAN, depth + 1),
                    SparkUnaryPrefixOperator.NOT);
        case IS_NULL:
            return new SparkUnaryPostfixOperation(generateExpression(getRandomType(), depth + 1),
                    SparkUnaryPostfixOperator.getRandom());
        case BETWEEN:
            operandType = getRandomType();
            return new SparkBetweenOperation(generateExpression(operandType, depth + 1),
                    generateExpression(operandType, depth + 1), generateExpression(operandType, depth + 1),
                    Randomly.getBoolean());
        case IN_LIST:
            operandType = getRandomType();
            return new SparkInOperation(generateExpression(operandType, depth + 1),
                    generateExpressions(operandType, Randomly.smallNumber() + 1, depth + 1), Randomly.getBoolean());
        case LIKE:
            return new SparkBinaryOperation(generateExpression(SparkDataType.STRING, depth + 1),
                    SparkConstant.createStringConstant(Randomly.fromOptions("a%", "%b", "_", "%", "a_", "")),
                    Randomly.fromOptions(SparkBinaryComparisonOperator.LIKE, SparkBinaryComparisonOperator.NOT_LIKE));
        case EXISTS:
            return new SparkExists(generateSubquery(null, SubqueryKind.EXISTS), Randomly.getBoolean());
        case IN_SUBQUERY:
            operandType = getRandomType();
            return new SparkInSubquery(generateExpression(operandType, depth + 1),
                    generateSubquery(operandType, SubqueryKind.IN), Randomly.getBoolean());
        case SCALAR_SUBQUERY_COMPARISON:
            operandType = Randomly.fromOptions(SparkDataType.INTEGER, SparkDataType.BIGINT, SparkDataType.DECIMAL,
                    SparkDataType.STRING, getRandomType());
            SparkExpression scalar = generateScalarSubquery(operandType);
            if (scalar == null) {
                return generateLeafNode(SparkDataType.BOOLEAN);
            }
            return new SparkBinaryOperation(generateExpression(getType(scalar), depth + 1), scalar,
                    SparkBinaryComparisonOperator.getRandom());
        case CASE:
            return generateCase(SparkDataType.BOOLEAN, depth);
        case COALESCE:
            return function(SparkFunctionName.COALESCE,
                    generateExpressions(SparkDataType.BOOLEAN, Randomly.smallNumber() + 2, depth + 1));
        case CAST_COMPARISON:
            return generateCastComparison();
        case NULL_BRANCH:
            // A NULL branch of an IF or a CASE, which a predicate may read as false.
            SparkExpression nullBranch = SparkConstant.createTypedLiteral("CAST(NULL AS BOOLEAN)");
            SparkExpression other = generateExpression(SparkDataType.BOOLEAN, depth + 1);
            SparkExpression test = generateExpression(SparkDataType.BOOLEAN, depth + 1);
            switch (Randomly.fromOptions(0, 1, 2)) {
            case 0:
                return function(SparkFunctionName.IF, List.of(test, nullBranch, other));
            case 1:
                return function(SparkFunctionName.IF, List.of(test, other, nullBranch));
            default:
                return new SparkCaseWhen(List.of(test), List.of(other), null);
            }
        case FACTORED_OR:
            // (k AND a) OR (k AND b): a condition that a common factor of an OR implies.
            SparkExpression common = generateCrossComparison(depth + 1);
            return new SparkBinaryOperation(
                    new SparkBinaryOperation(common, generateExpression(SparkDataType.BOOLEAN, depth + 1),
                            SparkBinaryLogicalOperator.AND),
                    new SparkBinaryOperation(common, generateExpression(SparkDataType.BOOLEAN, depth + 1),
                            SparkBinaryLogicalOperator.AND),
                    SparkBinaryLogicalOperator.OR);
        default:
            throw new AssertionError(node);
        }
    }

    // A column cast to a wider type, compared with a literal of that type at or beyond the range of the column's own:
    // what an optimizer unwraps into a comparison of the column itself.
    private SparkExpression generateCastComparison() {
        List<SparkColumn> candidates = columns.stream()
                .filter(c -> c.getType() == SparkDataType.INTEGER || c.getType() == SparkDataType.BIGINT
                        || c.getType() == SparkDataType.DECIMAL || c.getType() == SparkDataType.DATE)
                .collect(Collectors.toList());
        if (candidates.isEmpty()) {
            return generateLeafNode(SparkDataType.BOOLEAN);
        }
        SparkColumn column = Randomly.fromList(candidates);
        SparkDataType target;
        String literal;
        switch (column.getType()) {
        case INTEGER:
            target = Randomly.fromOptions(SparkDataType.BIGINT, SparkDataType.DECIMAL, SparkDataType.DOUBLE);
            if (target == SparkDataType.BIGINT) {
                literal = Randomly.fromOptions("2147483647L", "2147483648L", "-2147483648L", "-2147483649L", "2L",
                        "0L");
            } else if (target == SparkDataType.DECIMAL) {
                literal = Randomly.fromOptions("1.50", "2.00", "-0.50", "2147483648.00", "0.00");
            } else {
                literal = Randomly.fromOptions("1.5D", "2.0D", "-0.5D", "2.147483648E9D", "0.0D");
            }
            break;
        case BIGINT:
            target = Randomly.fromOptions(SparkDataType.DECIMAL, SparkDataType.DOUBLE);
            literal = target == SparkDataType.DECIMAL ? Randomly.fromOptions("1.50", "3.00", "-2.25", "0.00")
                    : Randomly.fromOptions("1.5D", "3.0D", "9.223372036854775807E18D", "0.0D");
            break;
        case DECIMAL:
            target = SparkDataType.DOUBLE;
            literal = Randomly.fromOptions("1.25D", "1.255D", "-1.25D", "10.75D", "0.0D");
            break;
        default:
            target = SparkDataType.TIMESTAMP;
            literal = Randomly.fromOptions("TIMESTAMP '2024-01-02 00:00:00'", "TIMESTAMP '2024-01-02 12:00:00'",
                    "TIMESTAMP '2024-01-01 23:59:59'");
            break;
        }
        SparkExpression cast = new SparkCastOperation(new SparkColumnReference(column), target);
        if (Randomly.getBooleanWithRatherLowProbability()) {
            return new SparkInOperation(cast,
                    List.of(SparkConstant.createTypedLiteral(literal), SparkConstant.createTypedLiteral(literal)),
                    Randomly.getBoolean());
        }
        return new SparkBinaryOperation(cast, SparkConstant.createTypedLiteral(literal),
                SparkBinaryComparisonOperator.getRandom());
    }

    // A comparison of columns of two FROM items, mostly an equality: a join condition.
    private SparkExpression generateCrossComparison(int depth) {
        List<SparkColumn[]> pairs = new ArrayList<>();
        for (int i = 0; i < itemColumns.size(); i++) {
            for (int j = i + 1; j < itemColumns.size(); j++) {
                for (SparkColumn a : itemColumns.get(i)) {
                    for (SparkColumn b : itemColumns.get(j)) {
                        if (a.getType() == b.getType() && columns.contains(a) && columns.contains(b)) {
                            pairs.add(new SparkColumn[] { a, b });
                        }
                    }
                }
            }
        }
        Operator op = Randomly.getBooleanWithRatherLowProbability() ? SparkBinaryComparisonOperator.getRandom()
                : SparkBinaryComparisonOperator.EQUALS;
        if (pairs.isEmpty()) {
            SparkDataType type = getRandomType();
            return new SparkBinaryOperation(generateExpression(type, depth + 1), generateExpression(type, depth + 1),
                    op);
        }
        SparkColumn[] pair = Randomly.fromList(pairs);
        return new SparkBinaryOperation(new SparkColumnReference(pair[0]), new SparkColumnReference(pair[1]), op);
    }

    private SparkExpression generateNumericNode(SparkDataType type, int depth) {
        List<String> options = new ArrayList<>(
                Arrays.asList("ARITH", "ARITH", "NEG", "ABS", "COALESCE", "NULLIF", "CASE", "IF", "GREATEST", "CAST"));
        if (subqueryDepth < MAX_SUBQUERY_DEPTH && !globalState.getSchema().getDatabaseTables().isEmpty()
                && !globalState.getDbmsSpecificOptions().subqueriesInConditions) {
            options.add("SCALAR_SUBQUERY");
        }
        switch (Randomly.fromList(options)) {
        case "ARITH":
            Operator op;
            if (type == SparkDataType.DOUBLE) {
                op = Randomly.fromOptions(SparkBinaryArithmeticOperator.ADD, SparkBinaryArithmeticOperator.SUB,
                        SparkBinaryArithmeticOperator.MULT, SparkBinaryArithmeticOperator.DIV);
            } else if (type == SparkDataType.DECIMAL) {
                // + and - keep the scale of DECIMAL(10,2), so every DECIMAL expression has scale 2.
                op = Randomly.fromOptions(SparkBinaryArithmeticOperator.ADD, SparkBinaryArithmeticOperator.SUB);
            } else {
                op = Randomly.fromOptions(SparkBinaryArithmeticOperator.ADD, SparkBinaryArithmeticOperator.SUB,
                        SparkBinaryArithmeticOperator.MULT);
            }
            return new SparkBinaryOperation(generateExpression(type, depth + 1), generateExpression(type, depth + 1),
                    op);
        case "NEG":
            return new SparkUnaryPrefixOperation(generateExpression(type, depth + 1), SparkUnaryPrefixOperator.MINUS);
        case "ABS":
            return function(SparkFunctionName.ABS, List.of(generateExpression(type, depth + 1)));
        case "COALESCE":
            return function(SparkFunctionName.COALESCE,
                    generateExpressions(type, Randomly.smallNumber() + 2, depth + 1));
        case "NULLIF":
            return function(SparkFunctionName.NULLIF,
                    List.of(generateExpression(type, depth + 1), generateExpression(type, depth + 1)));
        case "CASE":
            return generateCase(type, depth);
        case "IF":
            return function(SparkFunctionName.IF, List.of(generateExpression(SparkDataType.BOOLEAN, depth + 1),
                    generateExpression(type, depth + 1), generateExpression(type, depth + 1)));
        case "GREATEST":
            return function(Randomly.fromOptions(SparkFunctionName.GREATEST, SparkFunctionName.LEAST),
                    generateExpressions(type, Randomly.smallNumber() + 2, depth + 1));
        case "CAST":
            SparkDataType from = Randomly.fromOptions(SparkDataType.INTEGER, SparkDataType.BIGINT,
                    SparkDataType.DECIMAL);
            return new SparkCastOperation(generateExpression(from, depth + 1), type);
        case "SCALAR_SUBQUERY":
            SparkExpression scalar = generateScalarSubquery(type);
            return scalar == null ? generateLeafNode(type) : scalar;
        default:
            throw new AssertionError();
        }
    }

    private SparkExpression generateStringNode(int depth) {
        switch (Randomly.fromOptions("CONCAT", "UPPER", "COALESCE", "CASE", "SUBSTRING", "CAST")) {
        case "CONCAT":
            return new SparkBinaryOperation(generateExpression(SparkDataType.STRING, depth + 1),
                    generateExpression(SparkDataType.STRING, depth + 1), SparkBinaryArithmeticOperator.CONCAT);
        case "UPPER":
            return function(Randomly.fromOptions(SparkFunctionName.UPPER, SparkFunctionName.LOWER),
                    List.of(generateExpression(SparkDataType.STRING, depth + 1)));
        case "COALESCE":
            return function(SparkFunctionName.COALESCE,
                    generateExpressions(SparkDataType.STRING, Randomly.smallNumber() + 2, depth + 1));
        case "CASE":
            return generateCase(SparkDataType.STRING, depth);
        case "SUBSTRING":
            return function(SparkFunctionName.SUBSTRING,
                    List.of(generateExpression(SparkDataType.STRING, depth + 1),
                            SparkConstant.createIntConstant(Randomly.fromOptions(1, 2)),
                            SparkConstant.createIntConstant(Randomly.fromOptions(1, 2))));
        case "CAST":
            return new SparkCastOperation(generateExpression(SparkDataType.INTEGER, depth + 1), SparkDataType.STRING);
        default:
            throw new AssertionError();
        }
    }

    private SparkExpression generateTemporalNode(SparkDataType type, int depth) {
        switch (Randomly.fromOptions("COALESCE", "CASE", "SHIFT")) {
        case "COALESCE":
            return function(SparkFunctionName.COALESCE,
                    generateExpressions(type, Randomly.smallNumber() + 2, depth + 1));
        case "CASE":
            return generateCase(type, depth);
        case "SHIFT":
            if (type == SparkDataType.DATE) {
                return function(SparkFunctionName.DATE_ADD, List.of(generateExpression(SparkDataType.DATE, depth + 1),
                        SparkConstant.createIntConstant(Randomly.fromOptions(-1, 0, 1))));
            }
            return new SparkCastOperation(generateExpression(SparkDataType.DATE, depth + 1), SparkDataType.TIMESTAMP);
        default:
            throw new AssertionError();
        }
    }

    private SparkExpression generateCase(SparkDataType type, int depth) {
        int nr = Randomly.smallNumber() + 1;
        return new SparkCaseWhen(generateExpressions(SparkDataType.BOOLEAN, nr, depth + 1),
                generateExpressions(type, nr, depth + 1),
                Randomly.getBooleanWithRatherLowProbability() ? null : generateExpression(type, depth + 1));
    }

    private SparkExpression function(SparkFunctionName name, List<SparkExpression> args) {
        return new SparkFunction<>(args, name);
    }

    // ----- aggregates

    public SparkExpression generateAggregate(SparkDataType type, int depth) {
        boolean previous = allowAggregates;
        allowAggregates = false;
        try {
            List<SparkAggregateFunction> options = new ArrayList<>();
            options.add(SparkAggregateFunction.MIN);
            options.add(SparkAggregateFunction.MAX);
            if (type == SparkDataType.BIGINT) {
                options.add(SparkAggregateFunction.COUNT);
                options.add(SparkAggregateFunction.COUNT_STAR);
                options.add(SparkAggregateFunction.SUM);
            }
            if (type == SparkDataType.DECIMAL) {
                options.add(SparkAggregateFunction.SUM);
            }
            SparkAggregateFunction func = Randomly.fromList(options);
            if (func != SparkAggregateFunction.COUNT_STAR && Randomly.getBooleanWithRatherLowProbability()) {
                return typed(distinctAggregate(func, type, depth), type);
            }
            return typed(aggregate(func, type, depth), type);
        } finally {
            allowAggregates = previous;
        }
    }

    // func(DISTINCT ...) of a type as aggregate gives it; COUNT(*) has no DISTINCT form and stays as it is.
    public SparkExpression distinctAggregate(SparkAggregateFunction func, SparkDataType resultType, int depth) {
        distinctArgument = true;
        try {
            return aggregate(func, resultType, depth);
        } finally {
            distinctArgument = false;
        }
    }

    // An aggregate whose result has the given type: COUNT and SUM of integers are BIGINT.
    public SparkExpression aggregate(SparkAggregateFunction func, SparkDataType resultType, int depth) {
        // Only this aggregate's argument is DISTINCT, not those of the aggregates of its subqueries.
        boolean distinct = distinctArgument;
        distinctArgument = false;
        switch (func) {
        case COUNT_STAR:
            return typed(new SparkFunction<>(List.of(star()), SparkAggregateFunction.COUNT), SparkDataType.BIGINT);
        case COUNT:
            return typed(
                    new SparkFunction<>(List.of(argument(generateExpression(getRandomType(), depth + 1), distinct)),
                            func),
                    SparkDataType.BIGINT);
        case SUM:
            SparkDataType argType = resultType == SparkDataType.DECIMAL ? SparkDataType.DECIMAL
                    : Randomly.fromOptions(SparkDataType.INTEGER, SparkDataType.BIGINT);
            SparkExpression sum = new SparkFunction<>(
                    List.of(argument(generateExpression(argType, depth + 1), distinct)), func);
            if (resultType == SparkDataType.DECIMAL) {
                // SUM of DECIMAL(10,2) is DECIMAL(20,2): the same scale.
                return typed(sum, SparkDataType.DECIMAL);
            }
            return typed(sum, SparkDataType.BIGINT);
        case MIN:
        case MAX:
            return typed(
                    new SparkFunction<>(List.of(argument(generateExpression(resultType, depth + 1), distinct)), func),
                    resultType);
        default:
            throw new AssertionError(func);
        }
    }

    private static SparkExpression argument(SparkExpression expr, boolean distinct) {
        return distinct ? new SparkDistinctArgument(expr) : expr;
    }

    public static SparkExpression star() {
        return new SparkColumnReference(new SparkColumn("*", null, null));
    }

    public SparkExpression generateHavingClause() {
        allowAggregates = true;
        SparkExpression expr = generateCondition();
        allowAggregates = false;
        return expr;
    }

    // ----- subqueries

    private enum SubqueryKind {
        EXISTS, IN, SCALAR
    }

    private String freshAlias(String prefix) {
        return prefix + aliasCounter++;
    }

    private SparkTable aliasOf(SparkTable table, String alias) {
        List<SparkColumn> copies = new ArrayList<>();
        SparkTable aliasTable = new SparkTable(alias, copies, false);
        for (SparkColumn c : table.getColumns()) {
            copies.add(new SparkColumn(c.getName(), aliasTable, c.getType()));
        }
        return aliasTable;
    }

    // A subquery over one table of the schema, which may refer to the columns of the enclosing query.
    private SparkSelect generateSubquery(SparkDataType resultType, SubqueryKind kind) {
        SparkTable table = globalState.getSchema().getRandomTable();
        SparkTable alias = aliasOf(table, freshAlias("s"));
        List<SparkColumn> previousColumns = columns;
        List<SparkColumn> previousLocal = localColumns;
        List<SparkColumn> outer = localColumns;
        List<List<SparkColumn>> outerItems = itemColumns;
        boolean correlated = !outer.isEmpty() && Randomly.getBoolean();
        List<SparkColumn> inner = new ArrayList<>(alias.getColumns());
        localColumns = inner;
        boolean outerAggregates = allowAggregates;
        allowAggregates = false;
        subqueryDepth++;
        try {
            SparkSelect select = new SparkSelect();
            select.setFromList(List.of(new SparkAliasedTableReference(table, alias)));
            columns = inner;
            itemColumns = List.of(inner);
            if (kind == SubqueryKind.EXISTS) {
                select.setFetchColumns(List.of(Randomly.getBoolean() ? SparkConstant.createIntConstant(1)
                        : new SparkColumnReference(Randomly.fromList(inner))));
            } else {
                select.setFetchColumns(List.of(generateExpression(resultType)));
            }
            SparkExpression where = null;
            if (correlated) {
                List<SparkColumn> both = new ArrayList<>(inner);
                both.addAll(outer);
                columns = both;
                List<List<SparkColumn>> items = new ArrayList<>();
                items.add(inner);
                items.add(outer);
                itemColumns = items;
                // Mostly an equality of an inner and an outer column, the correlation Spark decorrelates.
                where = generateCrossComparison(1);
                if (Randomly.getBoolean()) {
                    where = new SparkBinaryOperation(where, generateCondition(), SparkBinaryLogicalOperator.AND);
                }
                columns = inner;
            } else if (Randomly.getBoolean()) {
                where = generateCondition();
            }
            select.setWhereClause(where);
            if (!correlated && kind != SubqueryKind.SCALAR && Randomly.getBooleanWithRatherLowProbability()) {
                // ORDER BY the one output column: the rows that LIMIT keeps are then the same in every plan.
                select.setOrderByClauses(List.of(new SparkPostfixText(SparkConstant.createIntConstant(1), "")));
                select.setLimitClause(SparkConstant.createIntConstant(Randomly.fromOptions(0, 1, 2, 3)));
            }
            if (kind == SubqueryKind.IN && !correlated && Randomly.getBooleanWithRatherLowProbability()) {
                select.setDistinct(true);
            }
            return select;
        } finally {
            subqueryDepth--;
            columns = previousColumns;
            localColumns = previousLocal;
            itemColumns = outerItems;
            allowAggregates = outerAggregates;
        }
    }

    // (SELECT AGG(x) FROM t WHERE ...), which has one row; null if no aggregate has the type.
    private SparkExpression generateScalarSubquery(SparkDataType type) {
        if (type == SparkDataType.BOOLEAN) {
            return null;
        }
        SparkSelect select = generateSubquery(type, SubqueryKind.SCALAR);
        SparkTable alias = ((SparkAliasedTableReference) select.getFromList().get(0)).getAlias();
        List<SparkColumn> outer = columns;
        List<SparkColumn> previousLocal = localColumns;
        boolean outerAggregates = allowAggregates;
        allowAggregates = false;
        columns = alias.getColumns();
        localColumns = alias.getColumns();
        subqueryDepth++;
        try {
            List<SparkAggregateFunction> options = new ArrayList<>(
                    Arrays.asList(SparkAggregateFunction.MIN, SparkAggregateFunction.MAX));
            if (type == SparkDataType.BIGINT) {
                options.add(SparkAggregateFunction.COUNT_STAR);
                options.add(SparkAggregateFunction.COUNT);
                options.add(SparkAggregateFunction.SUM);
            }
            if (type == SparkDataType.DECIMAL) {
                options.add(SparkAggregateFunction.SUM);
            }
            select.setFetchColumns(List.of(aggregate(Randomly.fromList(options), type, 1)));
        } finally {
            subqueryDepth--;
            columns = outer;
            localColumns = previousLocal;
            allowAggregates = outerAggregates;
        }
        return typed(new SparkScalarSubquery(select), type);
    }

    // ----- FROM clause

    @Override
    public SparkExpressionGenerator setTablesAndColumns(AbstractTables<SparkTable, SparkColumn> tables) {
        types.clear();
        aliasCounter = 0;
        columns = new ArrayList<>();
        localColumns = new ArrayList<>();
        fromItems = new ArrayList<>();
        joins = new ArrayList<>();
        itemColumns = new ArrayList<>();
        List<SparkTable> chosen = new ArrayList<>(tables.getTables());
        if (Randomly.getBooleanWithRatherLowProbability()) {
            chosen.add(Randomly.fromList(chosen)); // a self join
        }
        List<SparkExpression> items = new ArrayList<>();
        List<List<SparkColumn>> columnsOfItems = new ArrayList<>();
        for (SparkTable table : chosen) {
            if (Randomly.getBooleanWithRatherLowProbability() && derivedTableWanted()) {
                SparkDerivedTable derived = generateDerivedTable(table);
                items.add(derived);
                columnsOfItems.add(derived.getAlias().getColumns());
            } else {
                SparkTable alias = aliasOf(table, freshAlias("r"));
                items.add(new SparkAliasedTableReference(table, alias));
                columnsOfItems.add(alias.getColumns());
            }
        }
        List<SparkColumn> visible = new ArrayList<>(columnsOfItems.get(0));
        fromItems.add(items.get(0));
        itemColumns.add(columnsOfItems.get(0));
        boolean explicitJoins = items.size() > 1 && Randomly.getBoolean();
        for (int i = 1; i < items.size(); i++) {
            itemColumns.add(columnsOfItems.get(i));
            if (explicitJoins) {
                JoinType type = Randomly.fromOptions(JoinType.INNER, JoinType.LEFT_OUTER, JoinType.LEFT_OUTER,
                        JoinType.RIGHT_OUTER, JoinType.FULL_OUTER, JoinType.LEFT_SEMI, JoinType.LEFT_ANTI,
                        JoinType.CROSS, JoinType.INNER);
                List<SparkColumn> onColumns = new ArrayList<>(visible);
                onColumns.addAll(columnsOfItems.get(i));
                columns = onColumns;
                localColumns = onColumns;
                SparkExpression on = null;
                if (type != JoinType.CROSS) {
                    on = generateCrossComparison(1);
                    if (Randomly.getBooleanWithRatherLowProbability()) {
                        on = new SparkBinaryOperation(on, generateCondition(), SparkBinaryLogicalOperator.AND);
                    }
                }
                joins.add(new SparkJoin(items.get(i), type, on));
                if (type.keepsRightColumns()) {
                    visible.addAll(columnsOfItems.get(i));
                } else {
                    itemColumns.remove(itemColumns.size() - 1);
                }
            } else {
                fromItems.add(items.get(i));
                visible.addAll(columnsOfItems.get(i));
            }
        }
        columns = visible;
        localColumns = visible;
        return this;
    }

    private boolean derivedTableWanted() {
        return subqueryDepth < MAX_SUBQUERY_DEPTH;
    }

    // (SELECT ... FROM table ...) AS d: a projection, a filter, an aggregation, a set operation or a LIMIT.
    private SparkDerivedTable generateDerivedTable(SparkTable table) {
        SparkTable source = aliasOf(table, freshAlias("s"));
        List<SparkColumn> outer = columns;
        List<List<SparkColumn>> outerItems = itemColumns;
        List<SparkColumn> previousLocal = localColumns;
        boolean outerAggregates = allowAggregates;
        allowAggregates = false;
        subqueryDepth++;
        try {
            columns = source.getColumns();
            localColumns = source.getColumns();
            itemColumns = List.of(source.getColumns());
            List<SparkColumn> picked = Randomly.nonEmptySubset(source.getColumns());
            String name = freshAlias("d");
            List<SparkColumn> outputs = new ArrayList<>();
            SparkTable derivedAlias = new SparkTable(name, outputs, false);
            List<SparkExpression> fetch = new ArrayList<>();
            for (int i = 0; i < picked.size(); i++) {
                outputs.add(new SparkColumn("c" + i, derivedAlias, picked.get(i).getType()));
                fetch.add(new SparkAlias(new SparkColumnReference(picked.get(i)), "c" + i));
            }
            SparkSelect left = new SparkSelect();
            left.setFromList(List.of(new SparkAliasedTableReference(table, source)));
            left.setFetchColumns(fetch);
            if (Randomly.getBoolean()) {
                left.setWhereClause(generateCondition());
            }
            SparkExpression query;
            switch (Randomly.fromOptions("PLAIN", "DISTINCT", "GROUP", "SETOP", "SETOP", "LIMIT", "UNION_LIMIT",
                    "JOIN_LIMIT", "WINDOW", "WINDOW", "WINDOW")) {
            case "DISTINCT":
                left.setDistinct(true);
                query = left;
                break;
            case "GROUP":
                // GROUP BY the picked columns, with an aggregate beside them.
                left.setGroupByExpressions(
                        picked.stream().map(c -> new SparkColumnReference(c)).collect(Collectors.toList()));
                SparkAggregateFunction func = Randomly.fromOptions(SparkAggregateFunction.COUNT_STAR,
                        SparkAggregateFunction.COUNT, SparkAggregateFunction.SUM, SparkAggregateFunction.MAX);
                SparkDataType aggType = func == SparkAggregateFunction.MAX ? getRandomType()
                        : Randomly.fromOptions(SparkDataType.BIGINT, SparkDataType.DECIMAL);
                if (func == SparkAggregateFunction.COUNT_STAR || func == SparkAggregateFunction.COUNT) {
                    aggType = SparkDataType.BIGINT;
                }
                List<SparkExpression> withAggregate = new ArrayList<>(fetch);
                String aggName = "c" + picked.size();
                // Half the time an aggregate of DISTINCT values, and then sometimes a plain one beside it.
                boolean distinct = Randomly.getBoolean();
                withAggregate.add(new SparkAlias(
                        distinct ? distinctAggregate(func, aggType, 1) : aggregate(func, aggType, 1), aggName));
                outputs.add(new SparkColumn(aggName, derivedAlias, aggType));
                if (distinct && Randomly.getBoolean()) {
                    SparkAggregateFunction plain = Randomly.fromOptions(SparkAggregateFunction.COUNT_STAR,
                            SparkAggregateFunction.SUM, SparkAggregateFunction.MIN);
                    SparkDataType plainType = plain == SparkAggregateFunction.MIN ? getRandomType()
                            : SparkDataType.BIGINT;
                    String plainName = "c" + (picked.size() + 1);
                    withAggregate.add(new SparkAlias(aggregate(plain, plainType, 1), plainName));
                    outputs.add(new SparkColumn(plainName, derivedAlias, plainType));
                }
                left.setFetchColumns(withAggregate);
                if (Randomly.getBooleanWithRatherLowProbability()) {
                    // Outside an aggregate, HAVING can name only the grouped columns, in subqueries too.
                    List<SparkColumn> all = columns;
                    restrictColumns(picked);
                    allowAggregates = true;
                    left.setHavingClause(generateCondition());
                    allowAggregates = false;
                    restrictColumns(all);
                }
                query = left;
                break;
            case "SETOP":
                SparkTable other = globalState.getSchema().getRandomTable();
                SparkTable otherAlias = aliasOf(other, freshAlias("s"));
                columns = otherAlias.getColumns();
                localColumns = otherAlias.getColumns();
                itemColumns = List.of(otherAlias.getColumns());
                SparkSelect right = new SparkSelect();
                right.setFromList(List.of(new SparkAliasedTableReference(other, otherAlias)));
                List<SparkExpression> rightFetch = new ArrayList<>();
                for (int i = 0; i < picked.size(); i++) {
                    SparkDataType type = picked.get(i).getType();
                    SparkExpression expr = canGenerateColumnOfType(type) && Randomly.getBoolean() ? generateColumn(type)
                            : generateExpression(type);
                    rightFetch.add(new SparkAlias(new SparkCastOperation(expr, type), "c" + i));
                }
                right.setFetchColumns(rightFetch);
                if (Randomly.getBoolean()) {
                    right.setWhereClause(generateCondition());
                }
                query = new SparkSetOperation(left, right, SetOperator.getRandom());
                break;
            case "LIMIT":
                // ORDER BY every output column: the rows that LIMIT keeps are then the same in every plan.
                List<SparkExpression> orderBy = new ArrayList<>();
                for (int i = 1; i <= picked.size(); i++) {
                    orderBy.add(new SparkPostfixText(SparkConstant.createIntConstant(i), ""));
                }
                left.setOrderByClauses(orderBy);
                left.setLimitClause(SparkConstant.createIntConstant(Randomly.fromOptions(0, 1, 2, 3, 5)));
                query = left;
                break;
            case "UNION_LIMIT":
                // (SELECT ... UNION ALL SELECT ...) ORDER BY every column LIMIT n: a limit over a union.
                SparkTable second = globalState.getSchema().getRandomTable();
                SparkTable secondAlias = aliasOf(second, freshAlias("s"));
                columns = secondAlias.getColumns();
                localColumns = secondAlias.getColumns();
                itemColumns = List.of(secondAlias.getColumns());
                SparkSelect other2 = new SparkSelect();
                other2.setFromList(List.of(new SparkAliasedTableReference(second, secondAlias)));
                List<SparkExpression> otherFetch = new ArrayList<>();
                for (int i = 0; i < picked.size(); i++) {
                    otherFetch.add(new SparkAlias(new SparkCastOperation(generateExpression(picked.get(i).getType()),
                            picked.get(i).getType()), "c" + i));
                }
                other2.setFetchColumns(otherFetch);
                query = limited(new SparkSetOperation(left, other2, SetOperator.UNION_ALL), outputs);
                break;
            case "JOIN_LIMIT":
                // SELECT ... FROM a LEFT JOIN b ON ... ORDER BY every column LIMIT n: a limit over an outer join.
                SparkTable joined = globalState.getSchema().getRandomTable();
                SparkTable joinedAlias = aliasOf(joined, freshAlias("s"));
                List<SparkColumn> both = new ArrayList<>(source.getColumns());
                both.addAll(joinedAlias.getColumns());
                columns = both;
                localColumns = both;
                List<List<SparkColumn>> items = new ArrayList<>();
                items.add(source.getColumns());
                items.add(joinedAlias.getColumns());
                itemColumns = items;
                left.setJoinList(List.of(new SparkJoin(new SparkAliasedTableReference(joined, joinedAlias),
                        Randomly.fromOptions(JoinType.LEFT_OUTER, JoinType.RIGHT_OUTER, JoinType.FULL_OUTER),
                        generateCrossComparison(1))));
                query = limited(left, outputs);
                break;
            case "WINDOW":
                // A ranking function ordered by every picked column, so that only rows equal in every output column
                // tie; and half the time a filter above it that bounds the rank.
                List<SparkExpression> partitionBy = new ArrayList<>();
                for (SparkColumn c : Randomly.subset(picked)) {
                    partitionBy.add(new SparkColumnReference(c));
                }
                List<SparkExpression> windowOrder = new ArrayList<>();
                for (SparkColumn c : picked) {
                    windowOrder.add(new SparkPostfixText(new SparkColumnReference(c),
                            Randomly.fromOptions("", " DESC", " ASC NULLS LAST", " DESC NULLS FIRST")));
                }
                String rankName = "c" + picked.size();
                List<SparkExpression> withRank = new ArrayList<>(fetch);
                withRank.add(new SparkAlias(new SparkWindowFunction(
                        Randomly.fromOptions("ROW_NUMBER", "RANK", "DENSE_RANK"), partitionBy, windowOrder), rankName));
                outputs.add(new SparkColumn(rankName, derivedAlias, SparkDataType.INTEGER));
                left.setFetchColumns(withRank);
                query = Randomly.getBoolean() ? rankBounded(left, outputs) : left;
                break;
            default:
                query = left;
                break;
            }
            return new SparkDerivedTable(query, derivedAlias);
        } finally {
            subqueryDepth--;
            columns = outer;
            localColumns = previousLocal;
            itemColumns = outerItems;
            allowAggregates = outerAggregates;
        }
    }

    // SELECT the columns of query FROM (query) ORDER BY every column LIMIT n: the rows that LIMIT keeps are the same in
    // every plan.
    private SparkSelect limited(SparkExpression query, List<SparkColumn> outputs) {
        List<SparkColumn> innerColumns = new ArrayList<>();
        SparkTable inner = new SparkTable(freshAlias("u"), innerColumns, false);
        List<SparkExpression> fetch = new ArrayList<>();
        List<SparkExpression> orderBy = new ArrayList<>();
        for (int i = 0; i < outputs.size(); i++) {
            SparkColumn column = new SparkColumn(outputs.get(i).getName(), inner, outputs.get(i).getType());
            innerColumns.add(column);
            fetch.add(new SparkAlias(new SparkColumnReference(column), outputs.get(i).getName()));
            orderBy.add(new SparkPostfixText(SparkConstant.createIntConstant(i + 1), ""));
        }
        SparkSelect outer = new SparkSelect();
        outer.setFromList(List.of(new SparkDerivedTable(query, inner)));
        outer.setFetchColumns(fetch);
        outer.setOrderByClauses(orderBy);
        outer.setLimitClause(SparkConstant.createIntConstant(Randomly.fromOptions(0, 1, 2, 3, 5)));
        return outer;
    }

    // SELECT the columns of query FROM (query) WHERE its last column, a rank, is at most a small bound, and sometimes a
    // further condition.
    private SparkSelect rankBounded(SparkSelect query, List<SparkColumn> outputs) {
        List<SparkColumn> innerColumns = new ArrayList<>();
        SparkTable inner = new SparkTable(freshAlias("u"), innerColumns, false);
        List<SparkExpression> fetch = new ArrayList<>();
        for (SparkColumn output : outputs) {
            SparkColumn column = new SparkColumn(output.getName(), inner, output.getType());
            innerColumns.add(column);
            fetch.add(new SparkAlias(new SparkColumnReference(column), output.getName()));
        }
        SparkExpression rank = new SparkColumnReference(innerColumns.get(innerColumns.size() - 1));
        SparkBinaryComparisonOperator op = Randomly.fromOptions(SparkBinaryComparisonOperator.SMALLER_EQUALS,
                SparkBinaryComparisonOperator.SMALLER, SparkBinaryComparisonOperator.EQUALS);
        SparkExpression bound = new SparkBinaryOperation(rank,
                SparkConstant.createIntConstant(Randomly.fromOptions(0, 1, 2, 3)), op);
        if (Randomly.getBoolean()) {
            bound = new SparkBinaryOperation(SparkConstant.createIntConstant(Randomly.fromOptions(1, 2, 3)), rank,
                    SparkBinaryComparisonOperator.GREATER_EQUALS);
        }
        SparkSelect outer = new SparkSelect();
        outer.setFromList(List.of(new SparkDerivedTable(query, inner)));
        outer.setFetchColumns(fetch);
        if (Randomly.getBooleanWithRatherLowProbability()) {
            List<SparkColumn> previous = columns;
            List<SparkColumn> previousLocal = localColumns;
            List<List<SparkColumn>> previousItems = itemColumns;
            columns = innerColumns;
            localColumns = innerColumns;
            itemColumns = List.of(innerColumns);
            try {
                bound = new SparkBinaryOperation(bound, generateCondition(), SparkBinaryLogicalOperator.AND);
            } finally {
                columns = previous;
                localColumns = previousLocal;
                itemColumns = previousItems;
            }
        }
        outer.setWhereClause(bound);
        return outer;
    }

    // GROUP BY its expressions in ROLLUP, CUBE or GROUPING SETS, each set with or without the first expression, which
    // is in at least one set.
    public void groupInSets(SparkSelect select) {
        int n = select.getGroupByExpressions().size();
        Grouping grouping = Randomly.fromOptions(Grouping.ROLLUP, Grouping.CUBE, Grouping.SETS);
        // CUBE of n expressions is 2^n grouping sets: past a few, a query of small tables runs for minutes.
        if (grouping == Grouping.CUBE && n > 3) {
            grouping = Grouping.ROLLUP;
        }
        List<List<Integer>> sets = new ArrayList<>();
        if (grouping == Grouping.SETS) {
            List<Integer> all = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                all.add(i);
            }
            sets.add(all);
            for (int k = Randomly.smallNumber(); k > 0; k--) {
                sets.add(Randomly.subset(all).stream().sorted().collect(Collectors.toList()));
            }
        }
        select.setGrouping(grouping, sets);
    }

    @Override
    public List<SparkJoin> getRandomJoinClauses() {
        return joins;
    }

    @Override
    public List<SparkExpression> getTableRefs() {
        return fromItems;
    }

    @Override
    public SparkSelect generateSelect() {
        return new SparkSelect();
    }

    // A condition: of a WHERE, an ON or a HAVING.
    public SparkExpression generateCondition() {
        boolean previous = inCondition;
        inCondition = true;
        try {
            return generateExpression(SparkDataType.BOOLEAN);
        } finally {
            inCondition = previous;
        }
    }

    @Override
    public SparkExpression generateBooleanExpression() {
        if (itemColumns.size() > 1 && Randomly.getBoolean()) {
            // FROM a, b, ... WHERE a.k = b.k AND p: the join condition beside the random predicate.
            SparkExpression joinCondition = generateCrossComparison(1);
            for (int i = 2; i < itemColumns.size() && Randomly.getBoolean(); i++) {
                joinCondition = new SparkBinaryOperation(joinCondition, generateCrossComparison(1),
                        SparkBinaryLogicalOperator.AND);
            }
            return typed(new SparkBinaryOperation(joinCondition, generateCondition(), SparkBinaryLogicalOperator.AND),
                    SparkDataType.BOOLEAN);
        }
        return generateCondition();
    }

    @Override
    public SparkExpression generatePredicate() {
        return generateBooleanExpression();
    }

    @Override
    public SparkExpression negatePredicate(SparkExpression predicate) {
        return typed(new SparkUnaryPrefixOperation(predicate, SparkUnaryPrefixOperator.NOT), SparkDataType.BOOLEAN);
    }

    @Override
    public SparkExpression isNull(SparkExpression expr) {
        return typed(new SparkUnaryPostfixOperation(expr, SparkUnaryPostfixOperator.IS_NULL), SparkDataType.BOOLEAN);
    }

    @Override
    public List<SparkExpression> generateFetchColumns(boolean shouldCreateDummy) {
        if (Randomly.getBooleanWithRatherLowProbability()) {
            return List.of(star());
        }
        return Randomly.nonEmptySubset(columns).stream().map(c -> new SparkColumnReference(c))
                .collect(Collectors.toList());
    }

    public List<SparkColumn> getColumns() {
        return columns;
    }

    // Restricts the columns that expressions, and the subqueries in them, refer to: HAVING names only grouped ones.
    public void restrictColumns(List<SparkColumn> restricted) {
        columns = restricted;
        localColumns = restricted;
    }

    @Override
    public List<SparkExpression> generateOrderBys() {
        List<SparkExpression> expr = super.generateOrderBys();
        List<SparkExpression> newExpr = new ArrayList<>(expr.size());
        for (SparkExpression curExpr : expr) {
            if (Randomly.getBoolean()) {
                curExpr = new SparkOrderingTerm(curExpr, Ordering.getRandom());
            }
            newExpr.add(curExpr);
        }
        return newExpr;
    }

    // ----- NoREC

    @Override
    public String generateOptimizedQueryString(SparkSelect select, SparkExpression whereCondition,
            boolean shouldUseAggregate) {
        if (shouldUseAggregate) {
            select.setFetchColumns(List.of(new SparkCastOperation(
                    new SparkFunction<>(List.of(star()), SparkAggregateFunction.COUNT), SparkDataType.INTEGER)));
        } else {
            select.setFetchColumns(columns.stream().map(c -> new SparkColumnReference(c)).collect(Collectors.toList()));
        }
        select.setWhereClause(whereCondition);
        return select.asString();
    }

    @Override
    public String generateUnoptimizedQueryString(SparkSelect select, SparkExpression whereCondition) {
        SparkExpression flag = new SparkCaseWhen(List.of(whereCondition), List.of(SparkConstant.createIntConstant(1)),
                SparkConstant.createIntConstant(0));
        select.setFetchColumns(List.of(new SparkAlias(flag, "flag")));
        select.setWhereClause(null);
        return "SELECT CAST(COALESCE(SUM(flag), 0) AS INT) FROM (" + select.asString() + ") AS res";
    }

    // ----- EET

    @Override
    public EETTransformer<SparkExpression, ?> createTransformer() {
        return new SparkEETTransformer(this);
    }

    public String asString(SparkExpression expr) {
        return SparkToStringVisitor.asString(expr);
    }

    // ----- operators and functions

    public enum SparkUnaryPrefixOperator implements Operator {
        NOT("NOT"), PLUS("+"), MINUS("-");

        private String textRepr;

        SparkUnaryPrefixOperator(String textRepr) {
            this.textRepr = textRepr;
        }

        public static SparkUnaryPrefixOperator getRandom() {
            return Randomly.fromOptions(values());
        }

        @Override
        public String getTextRepresentation() {
            return textRepr;
        }
    }

    public enum SparkUnaryPostfixOperator implements Operator {
        IS_NULL("IS NULL"), IS_NOT_NULL("IS NOT NULL");

        private String textRepr;

        SparkUnaryPostfixOperator(String textRepr) {
            this.textRepr = textRepr;
        }

        public static SparkUnaryPostfixOperator getRandom() {
            return Randomly.fromOptions(values());
        }

        @Override
        public String getTextRepresentation() {
            return textRepr;
        }
    }

    public enum SparkBinaryComparisonOperator implements Operator {
        EQUALS("="), GREATER(">"), GREATER_EQUALS(">="), SMALLER("<"), SMALLER_EQUALS("<="), NOT_EQUALS("!="),
        NULL_SAFE_EQUALS("<=>"), LIKE(" LIKE "), NOT_LIKE(" NOT LIKE ");

        private String textRepr;

        SparkBinaryComparisonOperator(String textRepr) {
            this.textRepr = textRepr;
        }

        // The comparisons that every type has.
        public static SparkBinaryComparisonOperator getRandom() {
            return Randomly.fromOptions(EQUALS, EQUALS, GREATER, GREATER_EQUALS, SMALLER, SMALLER_EQUALS, NOT_EQUALS,
                    NULL_SAFE_EQUALS);
        }

        @Override
        public String getTextRepresentation() {
            return textRepr;
        }
    }

    public enum SparkBinaryLogicalOperator implements Operator {
        AND(" AND "), OR(" OR ");

        private String textRepr;

        SparkBinaryLogicalOperator(String textRepr) {
            this.textRepr = textRepr;
        }

        public static SparkBinaryLogicalOperator getRandom() {
            return Randomly.fromOptions(values());
        }

        @Override
        public String getTextRepresentation() {
            return textRepr;
        }
    }

    public enum SparkBinaryArithmeticOperator implements Operator {
        CONCAT("||"), ADD("+"), SUB("-"), MULT("*"), DIV("/");

        private String textRepr;

        SparkBinaryArithmeticOperator(String textRepr) {
            this.textRepr = textRepr;
        }

        public static SparkBinaryArithmeticOperator getRandom() {
            return Randomly.fromOptions(values());
        }

        @Override
        public String getTextRepresentation() {
            return textRepr;
        }
    }

    public enum SparkAggregateFunction {
        COUNT("COUNT"), COUNT_STAR("COUNT"), SUM("SUM"), MIN("MIN"), MAX("MAX");

        private final String name;

        SparkAggregateFunction(String name) {
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public enum SparkFunctionName {
        ABS, COALESCE, NULLIF, IF, GREATEST, LEAST, UPPER, LOWER, SUBSTRING, DATE_ADD;
    }
}
