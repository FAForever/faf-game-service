package com.faforever.server.message.utility;

import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.service.LobbySchemaDetails;
import com.fasterxml.classmate.ResolvedType;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonValue;
import com.github.victools.jsonschema.generator.CustomDefinition;
import com.github.victools.jsonschema.generator.MethodScope;
import com.github.victools.jsonschema.generator.Option;
import com.github.victools.jsonschema.generator.OptionPreset;
import com.github.victools.jsonschema.generator.SchemaGenerationContext;
import com.github.victools.jsonschema.generator.SchemaGenerator;
import com.github.victools.jsonschema.generator.SchemaGeneratorConfig;
import com.github.victools.jsonschema.generator.SchemaGeneratorConfigBuilder;
import com.github.victools.jsonschema.generator.SchemaKeyword;
import com.github.victools.jsonschema.generator.SchemaVersion;
import com.github.victools.jsonschema.module.jackson.JacksonOption;
import com.github.victools.jsonschema.module.jackson.JacksonSchemaModule;
import io.quarkus.runtime.Startup;
import io.smallrye.reactive.messaging.rabbitmq.IncomingRabbitMQMetadata;
import io.smallrye.reactive.messaging.rabbitmq.OutgoingRabbitMQMetadata;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.AccessLevel;
import lombok.Getter;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.eclipse.microprofile.reactive.messaging.Metadata;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.stream.Collectors;

@ApplicationScoped
public class LobbySchemaRegistrar {

    private static final JacksonSchemaModule JACKSON_MODULE = new JacksonSchemaModule(
            JacksonOption.FLATTENED_ENUMS_FROM_JSONPROPERTY, JacksonOption.INCLUDE_ONLY_JSONPROPERTY_ANNOTATED_METHODS);
    private static final PropertyNamingStrategies.SnakeCaseStrategy SNAKE_CASE_STRATEGY = new PropertyNamingStrategies.SnakeCaseStrategy();

    private final Emitter<LobbySchemaDetails> schemaDetailsEmitter;

    @Getter(AccessLevel.PACKAGE)
    private final Set<LobbySchemaDetails> lobbySchemaDetails = new HashSet<>();

    public LobbySchemaRegistrar(
            @Channel("lobby-schema-registration") Emitter<LobbySchemaDetails> schemaDetailsEmitter) {
        this.schemaDetailsEmitter = schemaDetailsEmitter;
    }

    @Startup
    void registerSchemasAndSendSchemas() {
        registerSchemasUsingTypeInfo(GameMessage.Client.class, LobbySchemaDetails.Direction.INBOUND, "game");
        registerSchemasUsingTypeInfo(GameMessage.Server.class, LobbySchemaDetails.Direction.OUTBOUND, "game");
        sendSchemaDetails(Metadata.of());
    }

    @Incoming("lobby-schema-request")
    CompletionStage<Void> handleSchemaRequest(Message<Map<String, String>> message) {
        Metadata metadata = message.getMetadata(IncomingRabbitMQMetadata.class).map(
                IncomingRabbitMQMetadata::getReplyTo).map(replyTo -> OutgoingRabbitMQMetadata.builder().withRoutingKey(
                replyTo).withExchange("").build()).map(Metadata::of).orElse(Metadata.of());
        sendSchemaDetails(metadata);
        return message.ack();
    }

    private void registerSchemasUsingTypeInfo(Class<?> baseMessageClass, LobbySchemaDetails.Direction direction,
                                              String route) {
        JsonTypeInfo typeInfo = baseMessageClass.getAnnotation(JsonTypeInfo.class);
        if (typeInfo == null) {
            throw new IllegalArgumentException("No JsonTypeInfo");
        }
        JsonSubTypes jsonSubTypes = baseMessageClass.getAnnotation(JsonSubTypes.class);
        if (jsonSubTypes == null) {
            throw new IllegalArgumentException("No JsonSubTypes");
        }
        Map<? extends Class<?>, String> identifierMap = Arrays.stream(jsonSubTypes.value()).collect(
                Collectors.toMap(JsonSubTypes.Type::value, JsonSubTypes.Type::name));
        String propertyName = typeInfo.property();

        SchemaGeneratorConfigBuilder builder = new SchemaGeneratorConfigBuilder(SchemaVersion.DRAFT_2020_12,
                                                                                OptionPreset.PLAIN_JSON);

        // Must be registered before the Jackson module so it takes precedence over its enum definition provider
        builder.forTypesInGeneral().withCustomDefinitionProvider(LobbySchemaRegistrar::createIntegerEnumDefinition);

        builder.with(JACKSON_MODULE)
               .with(Option.STANDARD_FORMATS, Option.ADDITIONAL_FIXED_TYPES,
                     Option.FORBIDDEN_ADDITIONAL_PROPERTIES_BY_DEFAULT, Option.MAP_VALUES_AS_ADDITIONAL_PROPERTIES,
                     Option.NONSTATIC_NONVOID_NONGETTER_METHODS, Option.FIELDS_DERIVED_FROM_ARGUMENTFREE_METHODS);

        builder.forTypesInGeneral()
               .withCustomDefinitionProvider(LobbySchemaRegistrar::createJsonValueDefinition)
               .withCustomDefinitionProvider(LobbySchemaRegistrar::createJsonCreatorDefinition);

        builder.forFields()
               .withPropertyNameOverrideResolver(
                       fieldScope -> SNAKE_CASE_STRATEGY.nameForField(null, null, fieldScope.getName()))
               .withNullableCheck(
                       fieldScope -> fieldScope.getRawMember().getAnnotatedType().getAnnotation(Nullable.class) != null)
               .withRequiredCheck(fieldScope -> fieldScope.getRawMember()
                                                          .getAnnotatedType()
                                                          .getAnnotation(Nullable.class) == null);

        // Record accessors are already covered by their fields; only extra @JsonProperty methods remain
        builder.forMethods()
               .withIgnoreCheck(LobbySchemaRegistrar::isRecordComponentAccessor)
               .withPropertyNameOverrideResolver(LobbySchemaRegistrar::methodPropertyName)
               .withNullableCheck(
                       methodScope -> methodScope.getRawMember().getAnnotatedReturnType().getAnnotation(Nullable.class) !=
                                      null)
               .withRequiredCheck(methodScope -> methodScope.getRawMember()
                                                            .getAnnotatedReturnType()
                                                            .getAnnotation(Nullable.class) == null);

        builder.forTypesInGeneral().withTypeAttributeOverride((objectNode, typeScope, context) -> {
            String command = identifierMap.get(typeScope.getType().getErasedType());
            if (command == null) {
                return;
            }

            objectNode.withObjectProperty(context.getKeyword(SchemaKeyword.TAG_PROPERTIES)).putObject(propertyName).put(
                    context.getKeyword(SchemaKeyword.TAG_CONST), command);
            objectNode.withArrayProperty(context.getKeyword(SchemaKeyword.TAG_REQUIRED)).add(propertyName);
        });

        SchemaGeneratorConfig config = builder.build();
        SchemaGenerator generator = new SchemaGenerator(config);

        identifierMap.forEach((messageClass, command) -> {
            ObjectNode schemaNode = generator.generateSchema(messageClass);
            lobbySchemaDetails.add(new LobbySchemaDetails(command, direction, schemaNode, route));
        });
    }

    private static boolean isRecordComponentAccessor(MethodScope methodScope) {
        Class<?> declaringType = methodScope.getDeclaringType().getErasedType();
        if (!declaringType.isRecord() || methodScope.getArgumentCount() > 0) {
            return false;
        }

        String methodName = methodScope.getDeclaredName();
        return Arrays.stream(declaringType.getRecordComponents())
                     .anyMatch(component -> component.getName().equals(methodName));
    }

    private static String methodPropertyName(MethodScope methodScope) {
        JsonProperty jsonProperty = methodScope.getAnnotation(JsonProperty.class);
        if (jsonProperty != null && !jsonProperty.value().isEmpty()) {
            return jsonProperty.value();
        }
        return SNAKE_CASE_STRATEGY.nameForField(null, null, methodScope.getDeclaredName());
    }

    /**
     * Enums annotated with {@code @JsonFormat(shape = NUMBER_INT)} are serialized as their ordinal.
     */
    private static @Nullable CustomDefinition createIntegerEnumDefinition(ResolvedType javaType,
                                                                          SchemaGenerationContext context) {
        Class<?> erasedType = javaType.getErasedType();
        if (!erasedType.isEnum()) {
            return null;
        }

        JsonFormat jsonFormat = erasedType.getAnnotation(JsonFormat.class);
        if (jsonFormat == null || (jsonFormat.shape() != JsonFormat.Shape.NUMBER_INT &&
                                   jsonFormat.shape() != JsonFormat.Shape.NUMBER)) {
            return null;
        }

        ObjectNode definition = context.getGeneratorConfig().createObjectNode();
        definition.put(context.getKeyword(SchemaKeyword.TAG_TYPE), context.getKeyword(SchemaKeyword.TAG_TYPE_INTEGER));
        ArrayNode values = definition.putArray(context.getKeyword(SchemaKeyword.TAG_ENUM));
        Arrays.stream(erasedType.getEnumConstants()).map(Enum.class::cast).mapToInt(Enum::ordinal).forEach(values::add);
        return new CustomDefinition(definition);
    }

    /**
     * Non-enum types serialized through a {@link JsonValue} method are represented by that method's return type.
     */
    private static @Nullable CustomDefinition createJsonValueDefinition(ResolvedType javaType,
                                                                        SchemaGenerationContext context) {
        Class<?> erasedType = javaType.getErasedType();
        if (erasedType.isEnum()) {
            return null;
        }

        return Arrays.stream(erasedType.getMethods())
                     .filter(method -> !Modifier.isStatic(method.getModifiers()))
                     .filter(method -> method.isAnnotationPresent(JsonValue.class))
                     .findFirst()
                     .map(method -> context.createDefinition(
                             context.getTypeContext().resolve(method.getGenericReturnType())))
                     .map(CustomDefinition::new)
                     .orElse(null);
    }

    /**
     * Types deserialized through a static {@link JsonCreator} factory (e.g. sealed interfaces dispatching on an
     * action) have no fields to derive a schema from, so the schema is built from the factory parameters instead.
     */
    private static @Nullable CustomDefinition createJsonCreatorDefinition(ResolvedType javaType,
                                                                          SchemaGenerationContext context) {
        Class<?> erasedType = javaType.getErasedType();
        if (erasedType.isEnum()) {
            return null;
        }

        Method creator = Arrays.stream(erasedType.getDeclaredMethods())
                               .filter(method -> Modifier.isStatic(method.getModifiers()))
                               .filter(method -> method.isAnnotationPresent(JsonCreator.class))
                               .findFirst()
                               .orElse(null);
        if (creator == null) {
            return null;
        }

        if (isDelegatingCreator(creator)) {
            Parameter delegate = creator.getParameters()[0];
            return new CustomDefinition(
                    context.createDefinition(context.getTypeContext().resolve(delegate.getParameterizedType())));
        }

        ObjectNode definition = context.getGeneratorConfig().createObjectNode();
        definition.put(context.getKeyword(SchemaKeyword.TAG_TYPE), context.getKeyword(SchemaKeyword.TAG_TYPE_OBJECT));
        ObjectNode properties = definition.putObject(context.getKeyword(SchemaKeyword.TAG_PROPERTIES));
        ArrayNode required = definition.putArray(context.getKeyword(SchemaKeyword.TAG_REQUIRED));
        for (Parameter parameter : creator.getParameters()) {
            JsonProperty jsonProperty = parameter.getAnnotation(JsonProperty.class);
            String propertyName = jsonProperty == null ?
                                  SNAKE_CASE_STRATEGY.nameForField(null, null,
                                                                   parameter.getName()) :
                                  jsonProperty.value();
            ObjectNode propertySchema = context.createDefinitionReference(
                    context.getTypeContext().resolve(parameter.getParameterizedType()));
            if (parameter.getAnnotatedType().isAnnotationPresent(Nullable.class)) {
                propertySchema = context.makeNullable(propertySchema);
            } else {
                required.add(propertyName);
            }
            properties.set(propertyName, propertySchema);
        }
        return new CustomDefinition(definition);
    }

    /**
     * Mirrors Jackson: a single-argument creator is delegating (the whole JSON value is passed to it) unless the mode
     * says otherwise or its parameter is named through {@link JsonProperty}.
     */
    private static boolean isDelegatingCreator(Method creator) {
        JsonCreator.Mode mode = creator.getAnnotation(JsonCreator.class).mode();
        if (mode == JsonCreator.Mode.DELEGATING) {
            return true;
        }
        if (mode == JsonCreator.Mode.PROPERTIES || creator.getParameterCount() != 1) {
            return false;
        }
        return !creator.getParameters()[0].isAnnotationPresent(JsonProperty.class);
    }

    private void sendSchemaDetails(Metadata metadata) {
        lobbySchemaDetails.forEach(
                lobbySchemaDetails -> schemaDetailsEmitter.send(Message.of(lobbySchemaDetails, metadata)));
    }
}
