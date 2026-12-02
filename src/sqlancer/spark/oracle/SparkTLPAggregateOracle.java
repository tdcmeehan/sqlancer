package sqlancer.spark.oracle;

import java.sql.SQLException;
import java.util.List;

import sqlancer.IgnoreMeException;
import sqlancer.Randomly;
import sqlancer.common.query.SQLQueryAdapter;
import sqlancer.common.query.SQLancerResultSet;
import sqlancer.spark.SparkGlobalState;
import sqlancer.spark.SparkSchema.SparkDataType;
import sqlancer.spark.SparkToStringVisitor;
import sqlancer.spark.ast.SparkAlias;
import sqlancer.spark.ast.SparkExpression;
import sqlancer.spark.gen.SparkExpressionGenerator.SparkAggregateFunction;

// TLP of an aggregate: MIN, MAX, SUM or COUNT over all rows equals that over the three partitions' results.
public class SparkTLPAggregateOracle extends SparkTLPBase {

    public SparkTLPAggregateOracle(SparkGlobalState state) {
        super(state);
    }

    @Override
    public void check() throws SQLException {
        super.check();
        initializePredicates();
        SparkAggregateFunction func = Randomly.fromOptions(SparkAggregateFunction.MIN, SparkAggregateFunction.MAX,
                SparkAggregateFunction.SUM, SparkAggregateFunction.COUNT, SparkAggregateFunction.COUNT_STAR);
        SparkDataType type;
        if (func == SparkAggregateFunction.SUM) {
            type = Randomly.fromOptions(SparkDataType.BIGINT, SparkDataType.DECIMAL);
        } else if (func == SparkAggregateFunction.COUNT || func == SparkAggregateFunction.COUNT_STAR) {
            type = SparkDataType.BIGINT;
        } else {
            type = Randomly.fromOptions(SparkDataType.values());
        }
        SparkExpression aggregate = gen.aggregate(func, type, 0);
        select.setFetchColumns(List.of(aggregate));
        String originalQuery = SparkToStringVisitor.asString(select);
        String firstResult = getAggregateResult(originalQuery);

        select.setFetchColumns(List.of(new SparkAlias(aggregate, "agg0")));
        StringBuilder metamorphic = new StringBuilder("SELECT ");
        metamorphic.append(func == SparkAggregateFunction.COUNT || func == SparkAggregateFunction.COUNT_STAR ? "SUM"
                : func.toString());
        metamorphic.append("(agg0) FROM (");
        SparkExpression[] partitions = { predicate, negatedPredicate, isNullPredicate };
        for (int i = 0; i < partitions.length; i++) {
            if (i != 0) {
                metamorphic.append(" UNION ALL ");
            }
            select.setWhereClause(partitions[i]);
            metamorphic.append(SparkToStringVisitor.asString(select));
        }
        metamorphic.append(") AS asdf");
        String metamorphicQuery = metamorphic.toString();
        String secondResult = getAggregateResult(metamorphicQuery);
        state.getState().getLocalState().log(
                "--" + originalQuery + ";\n--" + metamorphicQuery + "\n-- " + firstResult + "\n-- " + secondResult);
        if (firstResult == null ? secondResult != null
                : !firstResult.contentEquals(secondResult == null ? "" : secondResult)) {
            throw new AssertionError("the aggregates differ (" + firstResult + " and " + secondResult + ")\n"
                    + originalQuery + ";\n" + metamorphicQuery + ";");
        }
    }

    private String getAggregateResult(String queryString) throws SQLException {
        if (state.getOptions().logEachSelect()) {
            state.getLogger().writeCurrent(queryString);
        }
        SQLQueryAdapter q = new SQLQueryAdapter(queryString, errors);
        try (SQLancerResultSet result = q.executeAndGet(state)) {
            if (result == null) {
                throw new IgnoreMeException();
            }
            if (!result.next()) {
                return null;
            }
            return result.getString(1);
        }
    }
}
