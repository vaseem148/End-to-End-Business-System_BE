package app.mizan;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JavaType;

@Configuration
class ApiConfiguration {
  @Bean
  OpenAPI openApi() {
    return new OpenAPI()
        .info(
            new Info()
                .title("Mizan API")
                .version("1")
                .description(
                    "Money is in fils (1 AED = 100 fils). With preview=true a command is carried"
                        + " out, its entries are returned, and everything is rolled back."))
        .addSecurityItem(new SecurityRequirement().addList("token"))
        .schemaRequirement(
            "token",
            new SecurityScheme()
                .type(SecurityScheme.Type.HTTP)
                .scheme("bearer")
                .bearerFormat("JWT"));
  }

  /**
   * A component of a record is always there, unless it is marked as {@link Nullable}. The document
   * says so, and the TypeScript types that are generated from it are exact.
   */
  @Bean
  ModelConverter recordsAreComplete() {
    return new ModelConverter() {
      @Override
      public Schema<?> resolve(
          AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
        Schema<?> schema = chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
        JavaType java = type.getType() == null ? null : Json.mapper().constructType(type.getType());
        if (java == null || !java.getRawClass().isRecord()) return schema;
        Schema<?> model = context.getDefinedModels().get(java.getRawClass().getSimpleName());
        if (model != null && model.getProperties() != null) {
          List<String> required = new ArrayList<>();
          for (var component : java.getRawClass().getRecordComponents()) {
            if (!component.getAnnotatedType().isAnnotationPresent(Nullable.class)) {
              required.add(component.getName());
            }
          }
          model.setRequired(required);
        }
        return schema;
      }
    };
  }
}
