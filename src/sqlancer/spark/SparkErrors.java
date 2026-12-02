package sqlancer.spark;

import java.util.ArrayList;
import java.util.List;

import sqlancer.common.query.ExpectedErrors;

public final class SparkErrors {

    private SparkErrors() {
    }

    public static List<String> getExpressionErrors() {
        ArrayList<String> errors = new ArrayList<>();

        errors.add("cannot resolve");
        errors.add("AnalysisException");
        errors.add("data type mismatch");
        errors.add("undefined function");
        errors.add("mismatched input");
        errors.add("due to data type mismatch");

        // --- Invalid Literals
        errors.add("The value of the typed literal");

        errors.add("DATATYPE_MISMATCH");
        errors.add("cannot be cast to");

        errors.add("Overflow");
        errors.add("Divide by zero"); // Common if spark.sql.ansi.enabled is true
        errors.add("division by zero");

        // --- Group By / Aggregation errors ---
        errors.add("grouping expressions");
        errors.add("expression is neither present in the group by");
        errors.add("is not a valid grouping expression");
        errors.add("is not contained in either an aggregate function or the GROUP BY clause");

        // --- Spark 4 error classes of well-typed queries: runtime errors of ANSI mode, and the analyzer's
        // limits on subqueries and aggregates.
        errors.add("DIVIDE_BY_ZERO");
        errors.add("ARITHMETIC_OVERFLOW");
        errors.add("NUMERIC_VALUE_OUT_OF_RANGE");
        errors.add("CAST_OVERFLOW");
        errors.add("CAST_INVALID_INPUT");
        errors.add("DATETIME_OVERFLOW");
        errors.add("UNSUPPORTED_SUBQUERY_EXPRESSION_CATEGORY");
        errors.add("INVALID_SUBQUERY_EXPRESSION");
        errors.add("MISSING_AGGREGATION");
        errors.add("MISSING_GROUP_BY");
        errors.add("GROUP_BY_AGGREGATE");
        errors.add("NESTED_AGGREGATE_FUNCTION");
        errors.add("INVALID_WHERE_CONDITION");
        errors.add("ORDER_BY_POS_OUT_OF_RANGE");

        return errors;
    }

    public static void addExpressionErrors(ExpectedErrors errors) {
        errors.addAll(getExpressionErrors());
    }

    // The expression errors, and those of --expected-errors-file.
    public static ExpectedErrors expressionErrors(SparkGlobalState globalState) {
        ExpectedErrors errors = ExpectedErrors.newErrors().with(getExpressionErrors()).build();
        globalState.getDbmsSpecificOptions().addExtraErrors(errors);
        return errors;
    }

    public static List<String> getInsertErrors() {
        ArrayList<String> errors = new ArrayList<>();

        errors.add("not enough data columns");
        errors.add("cannot write to");
        errors.add("incompatible types");
        errors.add("too many data columns");
        errors.add("cannot be cast to");
        errors.add("Error running query");
        errors.add("The value of the typed literal");
        errors.add("Cannot safely cast"); // Found in logs: Decimal -> Date
        errors.add("AnalysisException"); // Spark throws this for almost all insert failures

        return errors;
    }

    public static void addInsertErrors(ExpectedErrors errors) {
        errors.addAll(getInsertErrors());
    }
}
