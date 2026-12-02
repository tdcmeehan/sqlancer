package sqlancer.spark.oracle;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import sqlancer.ComparatorHelper;
import sqlancer.Randomly;
import sqlancer.spark.SparkGlobalState;
import sqlancer.spark.SparkToStringVisitor;

// TLP of DISTINCT: the distinct rows of all rows are those of the three partitions, without duplicates.
public class SparkTLPDistinctOracle extends SparkTLPBase {

    public SparkTLPDistinctOracle(SparkGlobalState state) {
        super(state);
    }

    @Override
    public void check() throws SQLException {
        super.check();
        initializePredicates();
        select.setDistinct(true);
        String originalQueryString = SparkToStringVisitor.asString(select);
        List<String> resultSet = ComparatorHelper.getResultSetFirstColumnAsString(originalQueryString, errors, state);
        if (Randomly.getBoolean()) {
            select.setDistinct(false);
        }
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
