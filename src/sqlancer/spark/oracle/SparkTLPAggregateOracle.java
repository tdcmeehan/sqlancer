package sqlancer.spark.oracle;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import sqlancer.ComparatorHelper;
import sqlancer.IgnoreMeException;
import sqlancer.Randomly;
import sqlancer.common.query.SQLQueryAdapter;
import sqlancer.common.query.SQLancerResultSet;
import sqlancer.spark.SparkGlobalState;
import sqlancer.spark.SparkSchema.SparkColumn;
import sqlancer.spark.SparkSchema.SparkDataType;
import sqlancer.spark.SparkToStringVisitor;
import sqlancer.spark.ast.SparkAlias;
import sqlancer.spark.ast.SparkColumnReference;
import sqlancer.spark.ast.SparkExpression;
import sqlancer.spark.gen.SparkExpressionGenerator.SparkAggregateFunction;

// TLP of an aggregate: MIN, MAX, SUM or COUNT over all rows equals that over the three partitions' results. Half the
// time the aggregate is grouped by a column, and so are the partitions' results before they are merged.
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
        // MIN and MAX of the distinct values are those of all values: the partitions merge them alike.
        boolean distinct = (func == SparkAggregateFunction.MIN || func == SparkAggregateFunction.MAX)
                && Randomly.getBooleanWithRatherLowProbability();
        SparkExpression aggregate = distinct ? gen.distinctAggregate(func, type, 0) : gen.aggregate(func, type, 0);
        SparkExpression key = Randomly.getBoolean() ? new SparkColumnReference(Randomly.fromList(gen.getColumns()))
                : null;
        String merge = func == SparkAggregateFunction.COUNT || func == SparkAggregateFunction.COUNT_STAR ? "SUM"
                : func.toString();

        List<SparkExpression> fetch = new ArrayList<>();
        // ROLLUP, CUBE or GROUPING SETS of the key and other columns: a key can then have more than one row, of a
        // group and of the sets without the other columns, so both sides merge their rows by the key.
        boolean inSets = key != null && Randomly.getBoolean();
        if (key != null) {
            fetch.add(key);
            List<SparkExpression> keys = new ArrayList<>();
            keys.add(key);
            if (inSets) {
                for (SparkColumn c : Randomly.subset(gen.getColumns())) {
                    if (keys.size() < 4 && c != ((SparkColumnReference) key).getColumn()) {
                        keys.add(new SparkColumnReference(c));
                    }
                }
            }
            select.setGroupByExpressions(keys);
            if (inSets) {
                gen.groupInSets(select);
            }
        }
        fetch.add(aggregate);
        List<SparkExpression> aliased = new ArrayList<>();
        if (key != null) {
            aliased.add(new SparkAlias(key, "key0"));
        }
        aliased.add(new SparkAlias(aggregate, "agg0"));
        String merged = "SELECT " + (key == null ? "" : "key0, ") + merge + "(agg0) FROM (";
        select.setFetchColumns(inSets ? aliased : fetch);
        String originalQuery = inSets ? merged + SparkToStringVisitor.asString(select) + ") AS whole GROUP BY key0"
                : SparkToStringVisitor.asString(select);
        int columns = key == null ? 1 : 2;
        List<String> firstResult = getRows(originalQuery, columns);

        select.setFetchColumns(aliased);
        StringBuilder metamorphic = new StringBuilder(merged);
        SparkExpression[] partitions = { predicate, negatedPredicate, isNullPredicate };
        for (int i = 0; i < partitions.length; i++) {
            if (i != 0) {
                metamorphic.append(" UNION ALL ");
            }
            select.setWhereClause(partitions[i]);
            metamorphic.append(SparkToStringVisitor.asString(select));
        }
        metamorphic.append(") AS asdf");
        if (key != null) {
            metamorphic.append(" GROUP BY key0");
        }
        String metamorphicQuery = metamorphic.toString();
        List<String> secondResult = getRows(metamorphicQuery, columns);
        state.getState().getLocalState().log(
                "--" + originalQuery + ";\n--" + metamorphicQuery + "\n-- " + firstResult + "\n-- " + secondResult);
        if (!firstResult.equals(secondResult)) {
            throw new AssertionError("the aggregates differ (" + firstResult + " and " + secondResult + ")\n"
                    + originalQuery + ";\n" + metamorphicQuery + ";");
        }
    }

    // The rows of a query, each as the text of its columns, sorted. -0.0 is 0.0: MIN and MAX may keep either, since
    // they compare equal. An error can come with the first row, not with the
    // statement: it is expected or not as one there is.
    private List<String> getRows(String queryString, int columns) throws SQLException {
        if (state.getOptions().logEachSelect()) {
            state.getLogger().writeCurrent(queryString);
        }
        SQLQueryAdapter q = new SQLQueryAdapter(queryString, errors);
        List<String> rows = new ArrayList<>();
        try (SQLancerResultSet result = q.executeAndGet(state)) {
            if (result == null) {
                throw new IgnoreMeException();
            }
            try {
                while (result.next()) {
                    StringBuilder row = new StringBuilder();
                    for (int i = 1; i <= columns; i++) {
                        row.append(i == 1 ? "" : "|")
                                .append(ComparatorHelper.canonicalizeResultValue(result.getString(i)));
                    }
                    rows.add(row.toString());
                }
            } catch (SQLException e) {
                if (errors.errorIsExpected(e.getMessage())) {
                    throw new IgnoreMeException();
                }
                throw new AssertionError(queryString, e);
            }
        }
        Collections.sort(rows);
        return rows;
    }
}
