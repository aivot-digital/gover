package de.aivot.prosuna.backend.av.exceptions;

import de.aivot.prosuna.backend.utils.StringUtils;
import org.springframework.http.HttpStatus;

/**
 * ClamAV did not scan the file because it exceeds the scanner's StreamMaxLength. An unscanned file must not be accepted,
 * but unlike a failed connection, a smaller file solves this.
 */
public class AVFileTooLargeException extends AVCheckFailedException {
    public AVFileTooLargeException(String filename) {
        super(
                HttpStatus.BAD_REQUEST,
                "Die Datei ist zu groß, um sie auf Schadsoftware zu prüfen. Verwenden Sie eine kleinere Datei.",
                String.format("Der Virenscanner hat die Datei %s wegen ihrer Größe nicht geprüft.", StringUtils.quote(filename))
        );
    }
}
