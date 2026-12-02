package sqlancer.spark;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.beust.jcommander.Parameter;
import com.beust.jcommander.Parameters;

import sqlancer.DBMSSpecificOptions;
import sqlancer.OracleFactory;
import sqlancer.common.oracle.CompositeTestOracle;
import sqlancer.common.oracle.EETOracle;
import sqlancer.common.oracle.NoRECOracle;
import sqlancer.common.oracle.TLPWhereOracle;
import sqlancer.common.oracle.TestOracle;
import sqlancer.common.query.ExpectedErrors;
import sqlancer.spark.gen.SparkExpressionGenerator;
import sqlancer.spark.oracle.SparkTLPAggregateOracle;
import sqlancer.spark.oracle.SparkTLPDistinctOracle;
import sqlancer.spark.oracle.SparkTLPGroupByOracle;
import sqlancer.spark.oracle.SparkTLPHavingOracle;

@Parameters(separators = "=", commandDescription = "Spark SQL over Spark Connect (default port: "
        + SparkOptions.DEFAULT_PORT + ", default host: " + SparkOptions.DEFAULT_HOST + ")")
public class SparkOptions implements DBMSSpecificOptions<SparkOptions.SparkOracleFactory> {
    public static final String DEFAULT_HOST = "localhost";
    public static final int DEFAULT_PORT = 15002;
    private static final String REGEX_PREFIX = "regex:";

    @Parameter(names = "--oracle")
    public List<SparkOracleFactory> oracle = Arrays.asList(SparkOracleFactory.TLPWhere);

    @Parameter(names = "--ansi", description = "Keep spark.sql.ansi.enabled at its default (true) instead of setting it to false", arity = 1)
    public boolean ansi;

    @Parameter(names = "--expected-errors-file", description = "A file of further expected errors, one per line: a substring of the error message, or a regular expression after 'regex:'. Empty lines and lines that start with '#' are skipped")
    public String expectedErrorsFile;

    @Parameter(names = "--subquery-weight", description = "How many more times than other predicates EXISTS, IN and scalar subqueries are generated (0: as often)")
    public int subqueryWeight = 1;

    @Parameter(names = "--subqueries-in-conditions", description = "Generate EXISTS, IN and scalar subqueries only in conditions (WHERE, ON, HAVING, and the operands of AND, OR and NOT in them), and scalar ones only as an operand of a comparison there", arity = 1)
    public boolean subqueriesInConditions;

    @Parameter(names = "--max-rows-per-insert", description = "The most rows that one INSERT adds")
    public int maxRowsPerInsert = 8;

    @Parameter(names = "--empty-table-probability", description = "The probability, in percent, that a table gets no rows")
    public int emptyTableProbability = 10;

    private List<String> extraErrors;
    private List<String> extraRegexErrors;

    public enum SparkOracleFactory implements OracleFactory<SparkGlobalState> {
        TLPWhere {
            @Override
            public TestOracle<SparkGlobalState> create(SparkGlobalState globalState) throws SQLException {
                SparkExpressionGenerator gen = new SparkExpressionGenerator(globalState);
                return new TLPWhereOracle<>(globalState, gen, SparkErrors.expressionErrors(globalState));
            }
        },
        NoREC {
            @Override
            public TestOracle<SparkGlobalState> create(SparkGlobalState globalState) throws SQLException {
                SparkExpressionGenerator gen = new SparkExpressionGenerator(globalState);
                return new NoRECOracle<>(globalState, gen, SparkErrors.expressionErrors(globalState));
            }
        },
        TLPAggregate {
            @Override
            public TestOracle<SparkGlobalState> create(SparkGlobalState globalState) throws SQLException {
                return new SparkTLPAggregateOracle(globalState);
            }
        },
        TLPGroupBy {
            @Override
            public TestOracle<SparkGlobalState> create(SparkGlobalState globalState) throws SQLException {
                return new SparkTLPGroupByOracle(globalState);
            }
        },
        TLPDistinct {
            @Override
            public TestOracle<SparkGlobalState> create(SparkGlobalState globalState) throws SQLException {
                return new SparkTLPDistinctOracle(globalState);
            }
        },
        TLPHaving {
            @Override
            public TestOracle<SparkGlobalState> create(SparkGlobalState globalState) throws SQLException {
                return new SparkTLPHavingOracle(globalState);
            }
        },
        EET {
            @Override
            public TestOracle<SparkGlobalState> create(SparkGlobalState globalState) throws SQLException {
                SparkExpressionGenerator gen = new SparkExpressionGenerator(globalState);
                return new EETOracle<>(globalState, gen, SparkErrors.expressionErrors(globalState));
            }
        },
        QueryPartitioning {
            @Override
            public TestOracle<SparkGlobalState> create(SparkGlobalState globalState) throws Exception {
                List<TestOracle<SparkGlobalState>> oracles = new ArrayList<>();
                oracles.add(TLPWhere.create(globalState));
                oracles.add(TLPAggregate.create(globalState));
                oracles.add(TLPGroupBy.create(globalState));
                oracles.add(TLPDistinct.create(globalState));
                oracles.add(TLPHaving.create(globalState));
                return new CompositeTestOracle<>(oracles, globalState);
            }
        };
    }

    @Override
    public List<SparkOracleFactory> getTestOracleFactory() {
        return oracle;
    }

    // Adds the errors of --expected-errors-file, read once, to errors.
    public synchronized void addExtraErrors(ExpectedErrors errors) {
        if (expectedErrorsFile == null) {
            return;
        }
        if (extraErrors == null) {
            List<String> plain = new ArrayList<>();
            List<String> regexes = new ArrayList<>();
            try {
                for (String line : Files.readAllLines(Paths.get(expectedErrorsFile), StandardCharsets.UTF_8)) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                        continue;
                    }
                    if (trimmed.startsWith(REGEX_PREFIX)) {
                        regexes.add(trimmed.substring(REGEX_PREFIX.length()));
                    } else {
                        plain.add(trimmed);
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            extraErrors = plain;
            extraRegexErrors = regexes;
        }
        errors.addAll(extraErrors);
        errors.addAllRegexStrings(extraRegexErrors);
    }
}
