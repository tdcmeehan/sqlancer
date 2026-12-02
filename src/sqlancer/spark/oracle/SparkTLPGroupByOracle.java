package sqlancer.spark.oracle;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import sqlancer.ComparatorHelper;
import sqlancer.Randomly;
import sqlancer.spark.SparkGlobalState;
import sqlancer.spark.SparkToStringVisitor;

// TLP of GROUP BY: the groups of all rows are those of the three partitions, without duplicates.
public class SparkTLPGroupByOracle extends SparkTLPBase {

    public SparkTLPGroupByOracle(SparkGlobalState state) {
        super(state);
    }

    @Override
    public void check() throws SQLException {
        super.check();
        initializePredicates();
        select.setGroupByExpressions(select.getFetchColumns());
        // The groups of ROLLUP, CUBE and GROUPING SETS of a partition are among those of all rows too. DISTINCT: a NULL
        // of a set without the column and one of a group are the same row, and so are the rows of a set listed twice.
        if (Randomly.getBoolean()) {
            gen.groupInSets(select);
            select.setDistinct(true);
        }
        String originalQueryString = SparkToStringVisitor.asString(select);
        List<String> resultSet = ComparatorHelper.getResultSetFirstColumnAsString(originalQueryString, errors, state);

        select.setWhereClause(predicate);
        String firstQueryString = SparkToStringVisitor.asString(select);
        select.setWhereClause(negatedPredicate);
        String secondQueryString = SparkToStringVisitor.asString(select);
        select.setWhereClause(isNullPredicate);
        String thirdQueryString = SparkToStringVisitor.asString(select);
        List<String> combinedString = new ArrayList<>();
        List<String> secondResultSet = ComparatorHelper.getCombinedResultSetNoDuplicates(firstQueryString,
                secondQueryString, thirdQueryString, combinedString, true, state, errors);
        ComparatorHelper.assumeResultSetsAreEqual(resultSet, secondResultSet, originalQueryString, combinedString,
                state, ComparatorHelper::canonicalizeResultValue);
    }
}
