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
import sqlancer.common.oracle.TLPWhereOracle;
import sqlancer.common.oracle.TestOracle;
import sqlancer.common.query.ExpectedErrors;
import sqlancer.spark.gen.SparkExpressionGenerator;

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

    private List<String> extraErrors;
    private List<String> extraRegexErrors;

    public enum SparkOracleFactory implements OracleFactory<SparkGlobalState> {
        TLPWhere {
            @Override
            public TestOracle<SparkGlobalState> create(SparkGlobalState globalState) throws SQLException {
                SparkExpressionGenerator gen = new SparkExpressionGenerator(globalState);
                ExpectedErrors expectedErrors = SparkErrors.expressionErrors(globalState);
                return new TLPWhereOracle<>(globalState, gen, expectedErrors);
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
