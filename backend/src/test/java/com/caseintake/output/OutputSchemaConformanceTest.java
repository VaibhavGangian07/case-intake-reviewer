package com.caseintake.output;

import com.caseintake.output.OutputFixtures.Invalid;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;

import static com.caseintake.output.OutputFixtures.CATALOG;
import static com.caseintake.output.OutputFixtures.DOCUMENT;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Holds our code to the supplied schema file, checked by an independent JSON Schema validator (networknt, draft-07,
 * test scope only):
 * <ul>
 *   <li>the example and what we write from it are schema-valid;</li>
 *   <li>{@link OutputSchemaValidator} says "invalid" exactly when the real schema does, on every invalid output;</li>
 *   <li>{@link OutputValidator} rejects every one of them, so it is never looser than the real schema.</li>
 * </ul>
 */
class OutputSchemaConformanceTest {

    private static final JsonSchema SCHEMA = loadSchema();

    @Test
    void theSuppliedExampleIsSchemaValid() {
        assertThat(SCHEMA.validate(OutputFixtures.example())).isEmpty();
    }

    @Test
    void whatWeWriteIsSchemaValid() {
        ExtractionOutput output = OutputJson.bind(OutputFixtures.example()).orElseThrow();
        assertThat(SCHEMA.validate(OutputFixtures.tree(OutputJson.write(output)))).isEmpty();
    }

    static List<Invalid> invalidOutputs() {
        return OutputFixtures.invalidOutputs();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidOutputs")
    void ourSchemaMirrorAgreesWithTheRealSchema(Invalid invalid) {
        ObjectNode json = invalid.apply();
        Set<ValidationMessage> real = SCHEMA.validate(json);
        List<OutputViolation> mirror = OutputSchemaValidator.validate(json);

        assertThat(real.isEmpty()).as("real schema accepts '%s': %s", invalid.name(), real).isEqualTo(!invalid.schemaInvalid());
        assertThat(mirror.isEmpty()).as("mirror accepts '%s': %s", invalid.name(), mirror).isEqualTo(real.isEmpty());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidOutputs")
    void ourContractRejectsEveryInvalidOutput(Invalid invalid) {
        JsonNode json = invalid.apply();
        assertThat(OutputValidator.validate(json, CATALOG, DOCUMENT)).isNotEmpty();
    }

    @Test
    void integralFloatIsAnIntegerForBothValidators() {
        ObjectNode json = OutputFixtures.example();
        ((ObjectNode) json.get("cases").get(0)).put("case_index", 0.0);
        assertThat(SCHEMA.validate(json)).isEmpty();
        assertThat(OutputSchemaValidator.validate(json)).isEmpty();
    }

    private static JsonSchema loadSchema() {
        try (InputStream in = Files.newInputStream(OutputFixtures.REPO.resolve("schema/extraction.schema.json"))) {
            return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7).getSchema(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
