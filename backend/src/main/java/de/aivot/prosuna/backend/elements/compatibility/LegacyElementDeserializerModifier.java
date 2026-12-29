package de.aivot.prosuna.backend.elements.compatibility;

import de.aivot.prosuna.backend.elements.enums.SelectInputPresentation;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.deser.ValueDeserializerModifier;
import tools.jackson.databind.deser.std.DelegatingDeserializer;
import tools.jackson.databind.node.ObjectNode;

/** Normalizes legacy definitions only when reading their corresponding element types. */
public final class LegacyElementDeserializerModifier extends ValueDeserializerModifier {
    // This persisted type id must never be assigned to another element.
    public static final String LEGACY_RADIO_TYPE_ID = "11";

    @Override
    @Nonnull
    public ValueDeserializer<?> modifyDeserializer(@Nonnull DeserializationConfig config,
                                                    @Nonnull BeanDescription.Supplier bean,
                                                    @Nonnull ValueDeserializer<?> deserializer) {
        return bean.getBeanClass() == SelectInputElement.class || bean.getBeanClass() == FormLayoutElement.class
                ? new ElementCompatibilityDeserializer(deserializer) : deserializer;
    }

    private static void normalizeFormSettings(@Nonnull ObjectNode form) {
        for (var child : form.path("children")) {
            if (!(child instanceof ObjectNode step)) continue;
            switch (step.path("type").asString("")) {
                case ElementType.ID_IntroductionStep -> {
                    moveSetting(form, "additionalLogoSrc", step, "initiativeLogoLink");
                    moveSetting(form, "additionalLogoAlt", step, "initiativeName");
                }
                case ElementType.ID_SubmitStep -> moveSetting(form, "textPostSubmit", step, "textPostSubmit");
            }
        }
    }

    private static void moveSetting(@Nonnull ObjectNode form, @Nonnull String key,
                                    @Nonnull ObjectNode step, @Nonnull String legacyKey) {
        // An explicitly cleared form setting must win even if it precedes children in the JSON.
        if (!form.has(key) && step.has(legacyKey)) {
            form.set(key, step.get(legacyKey));
        }
        step.remove(legacyKey);
    }

    private static final class ElementCompatibilityDeserializer extends DelegatingDeserializer {
        private ElementCompatibilityDeserializer(@Nonnull ValueDeserializer<?> delegate) {
            super(delegate);
        }

        @Override
        @Nonnull
        protected ValueDeserializer<?> newDelegatingInstance(@Nonnull ValueDeserializer<?> delegate) {
            return new ElementCompatibilityDeserializer(delegate);
        }

        @Override
        @Nullable
        public Object deserialize(@Nonnull JsonParser parser, @Nonnull DeserializationContext context) {
            var node = context.readTree(parser);
            if (node instanceof ObjectNode object) {
                switch (object.path("type").asString("")) {
                    case LEGACY_RADIO_TYPE_ID -> {
                        object.put("type", ElementType.Select.getKey());
                        object.put("presentation", SelectInputPresentation.Radio.getKey());
                    }
                    case ElementType.ID_FormLayout -> normalizeFormSettings(object);
                }
            }
            try (var normalized = node.traverse(context)) {
                normalized.nextToken();
                return _delegatee.deserialize(normalized, context);
            }
        }
    }
}
