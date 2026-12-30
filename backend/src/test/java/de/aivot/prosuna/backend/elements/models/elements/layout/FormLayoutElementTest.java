package de.aivot.prosuna.backend.elements.models.elements.layout;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.BaseStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.GenericStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.IntroductionStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.SubmitStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.SummaryStepElement;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FormLayoutElementTest {
    private final JsonMapper mapper = JsonMapperTestUtils.createMapper();

    @Test
    void acceptsEverySubsetOfOptionalSectionsInOrder() {
        var sections = List.<BaseStepElement>of(new IntroductionStepElement(), new GenericStepElement(),
                new GenericStepElement(), new SummaryStepElement(), new SubmitStepElement());
        for (int mask = 0; mask < (1 << sections.size()); mask++) {
            var form = new FormLayoutElement().setPublicTitle("Formular");
            for (int i = 0; i < sections.size(); i++) {
                if ((mask & (1 << i)) != 0) form.addChild(sections.get(i));
            }
            assertTrue(form.validateConfiguration().isEmpty(), "Section mask: " + mask);
            assertEquals(Integer.bitCount(mask), form.getChildren().size());
        }
    }

    @Test
    void correctsMisplacedSectionsAndKeepsTheOriginalErrorForAuthoring() {
        var intro = new IntroductionStepElement();
        var summary = new SummaryStepElement();
        var submit = new SubmitStepElement();
        var first = new GenericStepElement().setTitle("Erster Abschnitt");
        for (var pair : List.of(List.of(first, intro), List.of(summary, first), List.of(submit, first), List.of(submit, summary))) {
            var form = new FormLayoutElement().setPublicTitle("Formular").setChildren(List.copyOf(pair));
            assertTrue(form.validateConfiguration().containsKey("children"));
            assertEquals(pair.reversed(), form.getChildren());
            form.setChildren(form.getChildren());
            assertTrue(form.validateConfiguration().isEmpty());
        }
    }

    @Test
    void readsAndStoresOneStableOrderWithoutPersistingTheOriginalValidationError() {
        var element = mapper.readValue("""
                {"type":0,"publicTitle":"Formular","children":[
                    {"type":18,"id":"submit","textPostSubmit":"Danke"},
                    {"type":1,"id":"first","title":"Erster Abschnitt"},
                    {"type":19,"id":"summary"},
                    {"type":1,"id":"second","title":"Zweiter Abschnitt"},
                    {"type":17,"id":"intro","initiativeName":"Verein"}
                ]}
                """, BaseElement.class);
        var form = assertInstanceOf(FormLayoutElement.class, element);
        assertEquals(List.of("intro", "first", "second", "summary", "submit"),
                form.getChildren().stream().map(BaseElement::getId).toList());
        assertEquals("Verein", form.getAdditionalLogoAlt());
        assertEquals("Danke", form.getTextPostSubmit());
        assertTrue(form.validateConfiguration().containsKey("children"));

        var saved = mapper.valueToTree(form);
        assertFalse(saved.has("sectionOrderCorrected"));
        var restored = mapper.treeToValue(saved, FormLayoutElement.class);
        assertEquals(form.getChildren(), restored.getChildren());
        assertTrue(restored.validateConfiguration().isEmpty());
    }

    @Test
    void flagsDuplicateSpecialSectionsWithoutDroppingAnyContent() {
        for (var section : List.<BaseStepElement>of(new IntroductionStepElement(), new SummaryStepElement(), new SubmitStepElement())) {
            var form = new FormLayoutElement().setPublicTitle("Formular").setChildren(List.of(section, section));
            assertTrue(form.validateConfiguration().containsKey("children"));
            assertEquals(2, form.getChildren().size());
        }
    }

    @Test
    void movesLegacySettingsToTheFormAndKeepsThemWhenSectionsAreRemoved() {
        var element = mapper.readValue("""
                {"type":0,"children":[
                    {"type":17,"initiativeLogoLink":"/logo.svg","initiativeName":"Förderverein","teaserText":"Kurzbeschreibung"},
                    {"type":"18","textPostSubmit":"**Danke**","textPreSubmit":"Bitte prüfen"}
                ]}
                """, BaseElement.class);

        var form = assertInstanceOf(FormLayoutElement.class, element);
        var saved = mapper.valueToTree(form);
        assertEquals("/logo.svg", saved.path("additionalLogoSrc").asString());
        assertEquals("Förderverein", saved.path("additionalLogoAlt").asString());
        assertEquals("**Danke**", saved.path("textPostSubmit").asString());
        var intro = saved.path("children").get(0);
        assertFalse(intro.has("initiativeLogoLink"));
        assertFalse(intro.has("initiativeName"));
        assertEquals("Kurzbeschreibung", intro.path("teaserText").asString());
        var submit = saved.path("children").get(1);
        assertFalse(submit.has("textPostSubmit"));
        assertEquals("Bitte prüfen", submit.path("textPreSubmit").asString());

        form.setChildren(List.of()).setAdditionalLogoCaption("© Verein");
        var restored = mapper.readValue(mapper.writeValueAsString(form), FormLayoutElement.class);
        assertEquals("/logo.svg", restored.getAdditionalLogoSrc());
        assertEquals("Förderverein", restored.getAdditionalLogoAlt());
        assertEquals("© Verein", restored.getAdditionalLogoCaption());
        assertEquals("**Danke**", restored.getTextPostSubmit());
    }

    @Test
    void takesTheFirstExplicitValuePerSettingFromDuplicateLegacySections() {
        var form = mapper.readValue("""
                {"type":0,"children":[
                    {"type":17,"initiativeLogoLink":null},
                    {"type":17,"initiativeLogoLink":"later.svg","initiativeName":"Verein"},
                    {"type":18,"textPostSubmit":"Erster Text"},
                    {"type":18,"textPostSubmit":"Zweiter Text"}
                ]}
                """, FormLayoutElement.class);

        assertNull(form.getAdditionalLogoSrc());
        assertEquals("Verein", form.getAdditionalLogoAlt());
        assertEquals("Erster Text", form.getTextPostSubmit());
        assertEquals(4, form.getChildren().size());
    }

    @Test
    void respectsExplicitFormSettingsIncludingClearedValuesInAnyPropertyOrder() {
        var form = mapper.readValue("""
                {"type":"0","additionalLogoSrc":null,"textPostSubmit":"","children":[
                    {"type":"17","initiativeLogoLink":"old.svg","initiativeName":"Alt"},
                    {"type":18,"textPostSubmit":"Alter Text"}
                ],"additionalLogoAlt":"Neu"}
                """, FormLayoutElement.class);

        assertNull(form.getAdditionalLogoSrc());
        assertEquals("Neu", form.getAdditionalLogoAlt());
        assertEquals("", form.getTextPostSubmit());
        assertFalse(mapper.valueToTree(form).path("children").get(1).has("textPostSubmit"));
    }
}
