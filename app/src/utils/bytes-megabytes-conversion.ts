// Binary megabytes, like the system-wide upload limits (Spring), ClamAV and Windows Explorer.
const BYTES_PER_MB = 1024 * 1024;

export const bytesToMegabytes = (bytes?: number | null) => {
    if (!bytes || bytes === 0) return undefined;
    return bytes / BYTES_PER_MB;
};

// Formats a size limit like the backend messages, for example „1,5 MB“.
export const formatMegabytes = (bytes: number) =>
    `${(bytes / BYTES_PER_MB).toLocaleString('de-DE', {maximumFractionDigits: 2})} MB`;

export const megabytesToBytes = (mb?: number | null) => {
    if (mb == null) return 0;
    // 0 MB => keine Begrenzung
    if (mb === 0) return 0;
    // runden auf ganze Bytes
    return Math.round(mb * BYTES_PER_MB);
};