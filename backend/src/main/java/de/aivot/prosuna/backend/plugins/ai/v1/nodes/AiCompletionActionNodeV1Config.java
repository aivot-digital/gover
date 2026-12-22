package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.enums.ElementType;

@LayoutElementPOJOBinding(id = AiCompletionActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class AiCompletionActionNodeV1Config {
    /** Common request settings, always populated by the configuration mapper. */
    public AiRequestConfig request = new AiRequestConfig();
}
