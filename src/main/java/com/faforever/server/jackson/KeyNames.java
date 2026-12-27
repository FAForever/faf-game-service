package com.faforever.server.jackson;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// The keys each option of a [KeyedOptionDeserializer] hierarchy is read from, listed on its parent type like
/// `JsonSubTypes`. Keys are matched case-insensitively.
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface KeyNames {

    Key[] value();

    /// The record every key not listed is read as, taking the key as sent and the
    /// [com.faforever.server.message.client.dto.OptionValue].
    Class<? extends Record> other();

    @Retention(RetentionPolicy.RUNTIME)
    @Target({})
    @interface Key {

        /// The option's record.
        Class<? extends Record> value();

        /// The key the option is read from.
        String name() default "";

        /// Further keys the option is read from, such as aliases.
        String[] names() default {};
    }
}
