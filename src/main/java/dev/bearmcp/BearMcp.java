package dev.bearmcp;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class BearMcp {
    private static final ObjectMapper JSON = new ObjectMapper();

    public static void main(String[] args) {
        SpringApplication.run(BearMcp.class, args);
    }

    @Bean
    Gateway gateway() {
        var profile = System.getenv().getOrDefault("BEAR_DEMO_PROFILE", "ops");
        var grant = Grant.demo(profile);
        return new Gateway(() -> grant, new AnalyticsAgent.Fixture());
    }

    @Bean
    List<SyncToolSpecification> tools(Gateway gateway) {
        return gateway.discover().entrySet().stream()
                .map(e -> specification(gateway, e.getKey(), e.getValue())).toList();
    }

    private SyncToolSpecification specification(Gateway gateway, Capability spec, Set<String> sites) {
        var schema = new McpSchema.JsonSchema("object", Map.of(
                "site", Map.of("type", "string", "enum", sites),
                spec.parameter, Map.of("type", "string", "enum", spec.options)),
                List.of("site", spec.parameter), false, null, null);
        var tool = McpSchema.Tool.builder().name(spec.id).description(spec.description)
                .inputSchema(schema).build();
        return SyncToolSpecification.builder().tool(tool).callHandler((exchange, request) -> {
            var result = gateway.call(spec, request.arguments());
            try {
                return McpSchema.CallToolResult.builder().isError(result.error())
                        .structuredContent(result.body()).addTextContent(JSON.writeValueAsString(result.body()))
                        .build();
            } catch (JsonProcessingException e) {
                return McpSchema.CallToolResult.builder().isError(true).addTextContent("SERIALIZATION_FAILED").build();
            }
        }).build();
    }
}
