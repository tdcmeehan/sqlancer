package sqlancer.spark.oracle;

import java.sql.SQLException;
import java.util.List;
import java.util.stream.Collectors;

import sqlancer.Randomly;
import sqlancer.common.gen.ExpressionGenerator;
import sqlancer.common.oracle.TernaryLogicPartitioningOracleBase;
import sqlancer.common.oracle.TestOracle;
import sqlancer.common.oracle.TestOracleUtils;
import sqlancer.spark.SparkErrors;
import sqlancer.spark.SparkGlobalState;
import sqlancer.spark.ast.SparkColumnReference;
import sqlancer.spark.ast.SparkExpression;
import sqlancer.spark.ast.SparkSelect;
import sqlancer.spark.gen.SparkExpressionGenerator;

public class SparkTLPBase extends TernaryLogicPartitioningOracleBase<SparkExpression, SparkGlobalState>
        implements TestOracle<SparkGlobalState> {

    protected SparkExpressionGenerator gen;
    protected SparkSelect select;

    public SparkTLPBase(SparkGlobalState state) {
        super(state);
        SparkErrors.addExpressionErrors(errors);
        state.getDbmsSpecificOptions().addExtraErrors(errors);
    }

    // The FROM clause of the query, and its fetch columns; the predicates are made by initializePredicates().
    @Override
    public void check() throws SQLException {
        gen = new SparkExpressionGenerator(state);
        gen.setTablesAndColumns(TestOracleUtils.getRandomTableNonEmptyTables(state.getSchema()));
        select = new SparkSelect();
        select.setFetchColumns(generateFetchColumns());
        select.setJoinClauses(gen.getRandomJoinClauses());
        select.setFromList(gen.getTableRefs());
        select.setWhereClause(null);
    }

    protected void initializePredicates() {
        initializeTernaryPredicateVariants();
    }

    protected List<SparkExpression> generateFetchColumns() {
        return Randomly.nonEmptySubset(gen.getColumns()).stream().map(c -> new SparkColumnReference(c))
                .collect(Collectors.toList());
    }

    @Override
    protected ExpressionGenerator<SparkExpression> getGen() {
        return gen;
    }
}
