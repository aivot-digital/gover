package de.aivot.prosuna.backend.plugins.core.v1.operators.identity;

import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.nocode.exceptions.NoCodeException;
import de.aivot.prosuna.backend.nocode.exceptions.NoCodeWrongArgumentCountException;
import de.aivot.prosuna.backend.nocode.models.NoCodeInstanceDataReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NoCodeIdentityOperatorsTest {
    private final NoCodeIdentityPresentOperator anyIdentity = new NoCodeIdentityPresentOperator();
    private final NoCodeIdentityProviderPresentOperator providerIdentity = new NoCodeIdentityProviderPresentOperator();

    @Test
    void shouldFindOneMatchingProviderAmongSeveralIdentities() throws Exception {
        var data = dataWith(account("applicant", "bundid"), account("company", "muk"));

        assertEquals(true, isPresent(data));
        assertEquals(true, isPresent(data, "bundid"));
        assertEquals(true, isPresent(data, " muk "));
        assertEquals(false, isPresent(data, "bayernid"));
    }

    @Test
    void shouldCountAnEmailAddressAsIdentityWithoutProvider() throws Exception {
        var data = dataWith(new IdentityData(null, "applicant", IdentityType.Email, null, null, null,
                "erika.muster@example.org", Map.of(), null, Map.of()));

        assertEquals(true, isPresent(data));
        assertEquals(false, isPresent(data, "bundid"));
        assertEquals(false, isPresent(data, (Object) null));
    }

    @Test
    void shouldBeFalseWithoutIdentities() throws Exception {
        for (var data : List.of(new ProcessExecutionData(), dataWith())) {
            assertEquals(false, isPresent(data));
            assertEquals(false, isPresent(data, "bundid"));
        }
        assertEquals(false, anyIdentity.evaluate(new DerivedRuntimeElementData()).getValue());
        assertEquals(false, providerIdentity.evaluate(new DerivedRuntimeElementData(), "bundid").getValue());
    }

    @Test
    void shouldRequireAProvider() {
        assertThrows(NoCodeWrongArgumentCountException.class, () -> providerIdentity
                .evaluateWithProcessData(new DerivedRuntimeElementData(), dataWith()));
        assertThrows(NoCodeException.class, () -> providerIdentity.validateLiteralArguments(List.of(NoCodeStaticValue.of(" "))));
        assertDoesNotThrow(() -> providerIdentity.validateLiteralArguments(List.of(NoCodeStaticValue.of("bundid"))));
        assertDoesNotThrow(() -> providerIdentity.validateLiteralArguments(List.of(new NoCodeInstanceDataReference("path"))));
    }

    private Object isPresent(ProcessExecutionData data) throws NoCodeException {
        return anyIdentity.evaluateWithProcessData(new DerivedRuntimeElementData(), data).getValue();
    }

    private Object isPresent(ProcessExecutionData data, Object provider) throws NoCodeException {
        return providerIdentity.evaluateWithProcessData(new DerivedRuntimeElementData(), data, provider).getValue();
    }

    private static ProcessExecutionData dataWith(IdentityData... identities) {
        var map = new IdentityDataMap();
        for (var identity : identities) {
            map.put(identity.identityId(), identity);
        }
        return new ProcessExecutionData().withIdentities(map);
    }

    private static IdentityData account(String identityId, String metadataIdentifier) {
        return new IdentityData(null, identityId, IdentityType.IdentityProvider, UUID.randomUUID(), metadataIdentifier,
                "unique-id", null, Map.of(), null, Map.of());
    }
}
