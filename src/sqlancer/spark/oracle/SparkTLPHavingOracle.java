package sqlancer.spark.oracle;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import sqlancer.ComparatorHelper;
import sqlancer.Randomly;
import sqlancer.spark.SparkGlobalState;
import sqlancer.spark.SparkSchema.SparkColumn;
import sqlancer.spark.SparkSchema.SparkDataType;
import sqlancer.spark.SparkToStringVisitor;
import sqlancer.spark.ast.SparkColumnReference;
import sqlancer.spark.ast.SparkExpression;

// TLP of HAVING: the groups of a GROUP BY are those that the three partitions of a HAVING keep.
public class SparkTLPHavingOracle extends SparkTLPBase {

    public SparkTLPHavingOracle(SparkGlobalState state) {
        super(state);
    }

    @Override
    public void check() throws SQLException {
        super.check();
        if (Randomly.getBoolean()) {
            select.setWhereClause(gen.generateExpression(SparkDataType.BOOLEAN));
        }
        List<SparkColumn> grouped = select.getFetchColumns().stream().map(c -> ((SparkColumnReference) c).getColumn())
                .collect(Collectors.toList());
        select.setGroupByExpressions(new ArrayList<>(select.getFetchColumns()));
        // Outside an aggregate, HAVING can name only the grouped columns.
        List<SparkColumn> all = gen.getColumns();
        gen.restrictColumns(grouped);
        initializePredicates();
        gen.restrictColumns(all);
        boolean orderBy = Randomly.getBoolean();
        if (orderBy) {
            select.setOrderByClauses(new ArrayList<>(select.getFetchColumns()));
        }
        select.setHavingClause(null);
        String originalQueryString = SparkToStringVisitor.asString(select);
        List<String> resultSet = ComparatorHelper.getResultSetFirstColumnAsString(originalQueryString, errors, state);

        select.setHavingClause(predicate);
        String firstQueryString = SparkToStringVisitor.asString(select);
        select.setHavingClause(negatedPredicate);
        String secondQueryString = SparkToStringVisitor.asString(select);
        select.setHavingClause(isNullPredicate);
        String thirdQueryString = SparkToStringVisitor.asString(select);
        List<String> combinedString = new ArrayList<>();
        List<String> secondResultSet = ComparatorHelper.getCombinedResultSet(firstQueryString, secondQueryString,
                thirdQueryString, combinedString, !orderBy, state, errors);
        ComparatorHelper.assumeResultSetsAreEqual(resultSet, secondResultSet, originalQueryString, combinedString,
                state, ComparatorHelper::canonicalizeResultValue);
    }

    @Override
    protected SparkExpression generatePredicate() {
        return gen.generateHavingClause();
    }
}
