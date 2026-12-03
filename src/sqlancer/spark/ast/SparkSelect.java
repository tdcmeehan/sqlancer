package sqlancer.spark.ast;

import java.util.List;
import java.util.stream.Collectors;

import sqlancer.common.ast.SelectBase;
import sqlancer.common.ast.newast.Select;
import sqlancer.spark.SparkSchema.SparkColumn;
import sqlancer.spark.SparkSchema.SparkTable;
import sqlancer.spark.SparkToStringVisitor;

public class SparkSelect extends SelectBase<SparkExpression>
        implements Select<SparkJoin, SparkExpression, SparkTable, SparkColumn>, SparkExpression {

    // How GROUP BY groups its expressions: as they are, or in the grouping sets of ROLLUP, CUBE or GROUPING SETS.
    public enum Grouping {
        PLAIN, ROLLUP, CUBE, SETS
    }

    private boolean isDistinct;
    private Grouping grouping = Grouping.PLAIN;
    // For SETS, each set as the places of its expressions in the GROUP BY list.
    private List<List<Integer>> groupingSets = List.of();

    public void setGrouping(Grouping grouping, List<List<Integer>> groupingSets) {
        this.grouping = grouping;
        this.groupingSets = groupingSets;
    }

    public Grouping getGrouping() {
        return grouping;
    }

    public List<List<Integer>> getGroupingSets() {
        return groupingSets;
    }

    public void setDistinct(boolean isDistinct) {
        this.isDistinct = isDistinct;
    }

    public boolean isDistinct() {
        return isDistinct;
    }

    @Override
    public void setJoinClauses(List<SparkJoin> joinStatements) {
        List<SparkExpression> expressions = joinStatements.stream().map(e -> (SparkExpression) e)
                .collect(Collectors.toList());
        setJoinList(expressions);
    }

    @Override
    public List<SparkJoin> getJoinClauses() {
        return getJoinList().stream().map(e -> (SparkJoin) e).collect(Collectors.toList());
    }

    @Override
    public String asString() {
        return SparkToStringVisitor.asString(this);
    }

}
