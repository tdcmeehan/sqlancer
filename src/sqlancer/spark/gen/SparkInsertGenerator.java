package sqlancer.spark.gen;

import java.util.List;
import java.util.stream.Collectors;

import sqlancer.IgnoreMeException;
import sqlancer.Randomly;
import sqlancer.common.query.ExpectedErrors;
import sqlancer.common.query.SQLQueryAdapter;
import sqlancer.spark.SparkErrors;
import sqlancer.spark.SparkGlobalState;
import sqlancer.spark.SparkSchema.SparkColumn;
import sqlancer.spark.SparkSchema.SparkTable;

// INSERT INTO t VALUES (...), ...: rows of values of each column's type, from small domains and with many NULLs,
// so that join and grouping keys repeat.
public final class SparkInsertGenerator {

    private SparkInsertGenerator() {
    }

    public static SQLQueryAdapter getQuery(SparkGlobalState globalState) {
        List<SparkTable> candidates = globalState.getSchema().getDatabaseTables().stream()
                .filter(t -> !t.isView() && !globalState.isKeptEmpty(t.getName())).collect(Collectors.toList());
        if (candidates.isEmpty()) {
            throw new IgnoreMeException();
        }
        SparkTable table = Randomly.fromList(candidates);
        StringBuilder sb = new StringBuilder("INSERT INTO ");
        sb.append(table.getName());
        sb.append(" VALUES ");
        int rows = 1 + (int) Randomly.getNotCachedInteger(0, globalState.getDbmsSpecificOptions().maxRowsPerInsert);
        for (int i = 0; i < rows; i++) {
            if (i != 0) {
                sb.append(", ");
            }
            sb.append("(");
            List<SparkColumn> columns = table.getColumns();
            for (int j = 0; j < columns.size(); j++) {
                if (j != 0) {
                    sb.append(", ");
                }
                if (Randomly.getBooleanWithRatherLowProbability() || Randomly.getBooleanWithRatherLowProbability()) {
                    sb.append("NULL");
                } else {
                    sb.append(SparkExpressionGenerator.generateNonNullConstant(columns.get(j).getType()));
                }
            }
            sb.append(")");
        }
        ExpectedErrors errors = new ExpectedErrors();
        SparkErrors.addInsertErrors(errors);
        errors.add("NOT_NULL_ASSERT_VIOLATION");
        errors.add("NOT_NULL_CONSTRAINT_VIOLATION");
        globalState.getDbmsSpecificOptions().addExtraErrors(errors);
        return new SQLQueryAdapter(sb.toString(), errors);
    }
}
