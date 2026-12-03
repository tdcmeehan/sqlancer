package sqlancer.spark;

import sqlancer.common.ast.newast.NewToStringVisitor;
import sqlancer.spark.ast.SparkAliasedTableReference;
import sqlancer.spark.ast.SparkCaseWhen;
import sqlancer.spark.ast.SparkCastOperation;
import sqlancer.spark.ast.SparkConstant;
import sqlancer.spark.ast.SparkDerivedTable;
import sqlancer.spark.ast.SparkExists;
import sqlancer.spark.ast.SparkExpression;
import sqlancer.spark.ast.SparkInSubquery;
import sqlancer.spark.ast.SparkJoin;
import sqlancer.spark.ast.SparkScalarSubquery;
import sqlancer.spark.ast.SparkSelect;
import sqlancer.spark.ast.SparkSetOperation;

public class SparkToStringVisitor extends NewToStringVisitor<SparkExpression> {

    @Override
    public void visitSpecific(SparkExpression expr) {
        if (expr instanceof SparkConstant) {
            visit((SparkConstant) expr);
        } else if (expr instanceof SparkSelect) {
            visit((SparkSelect) expr);
        } else if (expr instanceof SparkJoin) {
            visit((SparkJoin) expr);
        } else if (expr instanceof SparkCastOperation) {
            visit((SparkCastOperation) expr);
        } else if (expr instanceof SparkCaseWhen) {
            visit((SparkCaseWhen) expr);
        } else if (expr instanceof SparkExists) {
            visit((SparkExists) expr);
        } else if (expr instanceof SparkInSubquery) {
            visit((SparkInSubquery) expr);
        } else if (expr instanceof SparkScalarSubquery) {
            visit((SparkScalarSubquery) expr);
        } else if (expr instanceof SparkSetOperation) {
            visit((SparkSetOperation) expr);
        } else if (expr instanceof SparkDerivedTable) {
            visit((SparkDerivedTable) expr);
        } else if (expr instanceof SparkAliasedTableReference) {
            visit((SparkAliasedTableReference) expr);
        } else {
            throw new AssertionError(expr.getClass());
        }
    }

    private void visit(SparkConstant constant) {
        sb.append(constant.toString());
    }

    private void visit(SparkSelect select) {
        sb.append("SELECT ");
        if (select.isDistinct()) {
            sb.append("DISTINCT ");
        }
        visit(select.getFetchColumns());
        if (!select.getFromList().isEmpty()) {
            sb.append(" FROM ");
            visit(select.getFromList());
        }
        // A JOIN joins the item of the FROM list before it.
        for (SparkExpression join : select.getJoinList()) {
            visit(join);
        }
        if (select.getWhereClause() != null) {
            sb.append(" WHERE ");
            visit(select.getWhereClause());
        }
        if (!select.getGroupByExpressions().isEmpty()) {
            sb.append(" GROUP BY ");
            visit(select.getGroupByExpressions());
        }
        if (select.getHavingClause() != null) {
            sb.append(" HAVING ");
            visit(select.getHavingClause());
        }
        if (!select.getOrderByClauses().isEmpty()) {
            sb.append(" ORDER BY ");
            visit(select.getOrderByClauses());
        }
        if (select.getLimitClause() != null) {
            sb.append(" LIMIT ");
            visit(select.getLimitClause());
        }
        if (select.getOffsetClause() != null) {
            sb.append(" OFFSET ");
            visit(select.getOffsetClause());
        }
    }

    private void visit(SparkJoin join) {
        switch (join.getJoinType()) {
        case INNER:
            sb.append(" INNER JOIN ");
            break;
        case LEFT_OUTER:
            sb.append(" LEFT JOIN ");
            break;
        case RIGHT_OUTER:
            sb.append(" RIGHT JOIN ");
            break;
        case FULL_OUTER:
            sb.append(" FULL JOIN ");
            break;
        case LEFT_SEMI:
            sb.append(" LEFT SEMI JOIN ");
            break;
        case LEFT_ANTI:
            sb.append(" LEFT ANTI JOIN ");
            break;
        case CROSS:
            sb.append(" CROSS JOIN ");
            break;
        default:
            throw new UnsupportedOperationException("Join type not supported in Spark visitor: " + join.getJoinType());
        }
        visit(join.getRightTable());
        if (join.getOnClause() != null) {
            sb.append(" ON ");
            visit(join.getOnClause());
        }
    }

    private void visit(SparkCastOperation cast) {
        sb.append("CAST(");
        visit(cast.getExpression());
        sb.append(" AS ");
        sb.append(cast.getType().getSqlName());
        sb.append(")");
    }

    private void visit(SparkCaseWhen caseWhen) {
        sb.append("(CASE");
        for (int i = 0; i < caseWhen.getConditions().size(); i++) {
            sb.append(" WHEN ");
            visit(caseWhen.getConditions().get(i));
            sb.append(" THEN ");
            visit(caseWhen.getExpressions().get(i));
        }
        if (caseWhen.getElseExpr() != null) {
            sb.append(" ELSE ");
            visit(caseWhen.getElseExpr());
        }
        sb.append(" END)");
    }

    private void visit(SparkExists exists) {
        sb.append(exists.isNegated() ? "(NOT EXISTS (" : "(EXISTS (");
        visit(exists.getSubquery());
        sb.append("))");
    }

    private void visit(SparkInSubquery in) {
        sb.append("(");
        visit(in.getLeft());
        sb.append(in.isNegated() ? " NOT IN (" : " IN (");
        visit(in.getSubquery());
        sb.append("))");
    }

    private void visit(SparkScalarSubquery subquery) {
        sb.append("(");
        visit(subquery.getSubquery());
        sb.append(")");
    }

    private void visit(SparkSetOperation setOperation) {
        sb.append("(");
        visit(setOperation.getLeft());
        sb.append(") ");
        sb.append(setOperation.getOperator().getTextRepresentation());
        sb.append(" (");
        visit(setOperation.getRight());
        sb.append(")");
    }

    private void visit(SparkDerivedTable derived) {
        sb.append("(");
        visit(derived.getQuery());
        sb.append(") AS ");
        sb.append(derived.getAlias().getName());
    }

    private void visit(SparkAliasedTableReference ref) {
        sb.append(ref.getTable().getName());
        sb.append(" AS ");
        sb.append(ref.getAlias().getName());
    }

    public static String asString(SparkExpression expr) {
        SparkToStringVisitor visitor = new SparkToStringVisitor();
        visitor.visit(expr);
        return visitor.get();
    }
}
