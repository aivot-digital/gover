package de.aivot.prosuna.backend.ozgCloud.services;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DateInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RichTextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElementColumn;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.DateType;
import de.aivot.prosuna.backend.enums.TableColumnDataType;
import de.aivot.prosuna.backend.ozgCloud.models.OZGCloudFormDataItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OZGCloudDataFormatServiceTest {
    @Test
    void buildFormDataSendsMarkdownAsReadablePlainText() {
        var field = markdownField();
        var values = new AuthoredElementValues()
                .putLiteral("nachricht", "**Wichtig:** siehe [Antrag](https://example.org/antrag)");

        var items = new OZGCloudDataFormatService().buildFormData(field, values, new DerivedRuntimeElementData());

        assertEquals(1, items.size());
        assertEquals("Nachricht", items.getFirst().label());
        assertEquals("Wichtig: siehe Antrag (https://example.org/antrag)", items.getFirst().stringValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  \n "})
    void buildFormDataSendsMissingMarkdownAsNoAnswer(String markdown) {
        var values = new AuthoredElementValues().putLiteral("nachricht", markdown);

        var items = new OZGCloudDataFormatService().buildFormData(markdownField(), values, new DerivedRuntimeElementData());

        assertEquals("Keine Angabe", items.getFirst().stringValue());
    }

    @Test
    void buildFormDataNestsFieldsBelowTheirHeadlines() {
        var group = new GroupLayoutElement();
        group.setId("group");
        group.setChildren(List.of(
                text("a"),
                headline("small-1", true), text("b"),
                headline("small-2", true), text("c"),
                headline("large-1", false), text("d"),
                headline("small-3", true), text("e"),
                headline("large-2", false), text("f")
        ));

        var items = new OZGCloudDataFormatService().buildFormData(group, new AuthoredElementValues(), new DerivedRuntimeElementData());

        assertEquals("a small-1[b] small-2[c] large-1[d small-3[e]] large-2[f]", structure(items));
    }

    @Test
    void buildFormDataSkipsHiddenHeadlines() {
        var group = new GroupLayoutElement();
        group.setId("group");
        group.setChildren(List.of(headline("visible", false), headline("hidden", false), text("a")));
        var data = new DerivedRuntimeElementData();
        data.getElementStates().put("hidden", ComputedElementState.create().setVisible(false));

        var items = new OZGCloudDataFormatService().buildFormData(group, new AuthoredElementValues(), data);

        assertEquals("visible[a]", structure(items));
    }

    @ParameterizedTest
    @CsvSource({"Day, 2025-03-14, 2025-03-14", "Month, 2025-03, 2025-03-01", "Year, 2025, 2025-01-01"})
    void buildFormDataSendsCompleteDates(DateType mode, String value, String expected) {
        var field = new DateInputElement();
        field.setId("datum");
        field.setLabel("Datum");
        field.setMode(mode);

        var items = new OZGCloudDataFormatService()
                .buildFormData(field, new AuthoredElementValues().putLiteral("datum", value), new DerivedRuntimeElementData());

        assertEquals(expected, items.getFirst().dateValue());
    }

    @Test
    void buildFormDataReadsTableCellsByColumnKey() {
        var table = new TableInputElement();
        table.setId("table");
        table.setLabel("Tabelle");
        table.setFields(List.of(
                new TableInputElementColumn().setKey("text").setLabel("Größe").setDatatype(TableColumnDataType.String),
                new TableInputElementColumn().setKey("zahl").setLabel("Größe").setDatatype(TableColumnDataType.Number)
        ));
        List<Map<String, Object>> rows = List.of(Map.of("text", "klein", "zahl", 3), Map.of());

        var items = new OZGCloudDataFormatService()
                .buildFormData(table, new AuthoredElementValues().putLiteral("table", rows), new DerivedRuntimeElementData())
                .getFirst().formItems();

        assertEquals(List.of(
                new OZGCloudFormDataItem("table_0_text", "Größe", "klein", null, null, null, null),
                new OZGCloudFormDataItem("table_0_zahl", "Größe", null, 3, null, null, null)
        ), items.getFirst().formItems());
        // OZG-Cloud rejects the whole request if an item has no value.
        assertEquals(List.of("Keine Angabe", "Keine Angabe"),
                items.getLast().formItems().stream().map(OZGCloudFormDataItem::stringValue).toList());
    }

    private static String structure(List<OZGCloudFormDataItem> items) {
        return items.stream()
                .map(item -> item.name() + (item.formItems() == null ? "" : "[" + structure(item.formItems()) + "]"))
                .collect(Collectors.joining(" "));
    }

    private static HeadlineContentElement headline(String id, boolean small) {
        var headline = new HeadlineContentElement().setContent(id).setSmall(small);
        headline.setId(id);
        return headline;
    }

    private static TextInputElement text(String id) {
        var field = new TextInputElement();
        field.setId(id);
        field.setLabel(id);
        return field;
    }

    private static RichTextInputElement markdownField() {
        var field = new RichTextInputElement();
        field.setId("nachricht");
        field.setLabel("Nachricht");
        return field;
    }
}
