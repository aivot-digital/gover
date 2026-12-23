package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A list whose form shows only the name of each member, while the process data also contain the age. */
final class ListRowTestSupport {
    static final Map<String, Object> PROCESS_DATA = Map.of("members", List.of(
            Map.of("name", "Ada", "age", 33),
            Map.of("name", "Bob", "age", 41)));
    static final List<Map<String, Object>> MEMBERS_WITHOUT_ADA = List.of(Map.of("name", "Bob", "age", 41));

    private ListRowTestSupport() {
    }

    static ReplicatingContainerLayoutElement membersList() {
        var name = new TextInputElement();
        name.setId("memberName");
        name.setDestinationKey("name");
        var members = new ReplicatingContainerLayoutElement();
        members.setId("membersList");
        members.setDestinationKey("members");
        members.setChildren(List.of(name));
        return members;
    }

    /** A list that nobody can edit, because a script computes its rows. */
    static ReplicatingContainerLayoutElement computedMembersList(String code) {
        var members = membersList();
        members.setDisabled(true);
        members.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(code)));
        return members;
    }

    /** The list with the names of the pets that each member has, while the process data also contain their chip. */
    static ReplicatingContainerLayoutElement membersListWithPets() {
        var petName = new TextInputElement();
        petName.setId("petName");
        petName.setDestinationKey("name");
        var pets = new ReplicatingContainerLayoutElement();
        pets.setId("petsList");
        pets.setDestinationKey("pets");
        pets.setChildren(List.of(petName));
        var members = membersList();
        members.setChildren(List.of(members.getChildren().getFirst(), pets));
        return members;
    }

    /** The rows of the task view, which the browser sends back with their IDs. */
    static List<ReplicatingContainerLayoutElementValue> rows(AuthoredElementValues viewData) {
        return new ArrayList<>(ReplicatingContainerLayoutElement._formatValue(viewData.getLiteral("membersList")));
    }

    static AuthoredElementValues withoutFirstRow(AuthoredElementValues viewData) {
        var rows = rows(viewData);
        return new AuthoredElementValues().putLiteral("membersList", rows.subList(1, rows.size()));
    }
}
