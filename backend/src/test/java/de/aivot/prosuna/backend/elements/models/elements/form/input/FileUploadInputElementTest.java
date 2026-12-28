package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.exceptions.ValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FileUploadInputElementTest {
    @Test
    void acceptsFilesLargerThanTenMegabytesBecauseUploadsAreLimitedByTheStorageProvider() {
        var element = new FileUploadInputElement().setExtensions(List.of("pdf"));

        assertDoesNotThrow(() -> element.performValidation(List.of(file(50 * 1024 * 1024))));
    }

    @Test
    void stillRejectsFilesWithoutValidSize() {
        var element = new FileUploadInputElement().setExtensions(List.of("pdf"));

        assertThrows(ValidationException.class, () -> element.performValidation(List.of(file(0))));
    }

    @Test
    void requiresTheSizeOnlyForFilesThatAreNotStoredYet() {
        var element = new FileUploadInputElement().setExtensions(List.of("pdf"));

        assertDoesNotThrow(() -> element.performValidation(List.of(file(null))));
        assertThrows(ValidationException.class, () -> element.performValidation(List.of(file(null).setUri("blob:nachweis"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "process-instance-attachment:",
            "process-instance-attachment:abc",
            "process-instance-attachment:144e411f-f419-4f4d-b848",
            "process-instance-attachment://144e411f-f419-4f4d-b848-c970ba20107c"
    })
    void requiresTheSizeForReferencesThatCannotBeParsed(String uri) {
        var element = new FileUploadInputElement().setExtensions(List.of("pdf"));

        assertThrows(ValidationException.class, () -> element.performValidation(List.of(file(null).setUri(uri))));
    }

    private static FileUploadInputElementItem file(Integer size) {
        return new FileUploadInputElementItem()
                .setName("nachweis.pdf")
                .setUri("process-instance-attachment:144e411f-f419-4f4d-b848-c970ba20107c")
                .setSize(size);
    }
}
