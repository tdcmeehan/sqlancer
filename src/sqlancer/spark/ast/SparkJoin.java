package sqlancer.spark.ast;

import sqlancer.common.ast.newast.Join;
import sqlancer.spark.SparkSchema.SparkColumn;
import sqlancer.spark.SparkSchema.SparkTable;

public class SparkJoin implements SparkExpression, Join<SparkExpression, SparkTable, SparkColumn> {

    private final SparkExpression rightTable;
    private final JoinType joinType;
    private SparkExpression onClause;

    public enum JoinType {
        INNER, LEFT_OUTER, RIGHT_OUTER, FULL_OUTER, LEFT_SEMI, LEFT_ANTI, CROSS;

        // Whether the columns of the right side are visible after the join.
        public boolean keepsRightColumns() {
            return this != LEFT_SEMI && this != LEFT_ANTI;
        }
    }

    public SparkJoin(SparkExpression rightTable, JoinType joinType, SparkExpression onClause) {
        this.rightTable = rightTable;
        this.joinType = joinType;
        this.onClause = onClause;
    }

    public SparkExpression getRightTable() {
        return rightTable;
    }

    public JoinType getJoinType() {
        return joinType;
    }

    public SparkExpression getOnClause() {
        return onClause;
    }

    @Override
    public void setOnClause(SparkExpression onClause) {
        this.onClause = onClause;
    }
}
