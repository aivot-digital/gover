declare var AppConfig: {
    knownFileExtensions: {
        name: string;
        mime: string;
        extensions: string[];
    }[];
    providerName: string;
    systemTheme: {
        id: number;
        name: string;
        primaryColor: string;
        secondaryColor: string;
        primaryColorDark: string | null;
        secondaryColorDark: string | null;
        faviconKey: string | null;
        logoKey: string | null;
        logoKeyDark: string | null;
    };
    systemConfigs: {
        ProviderName: string;
        SystemTheme: string;
        'dashboard.activity.enabled'?: boolean;
        'dashboard.activity.period'?: string;
    };
    faviconUrl: string | null;
    logoUrl: string | null;
    logoUrlDark: string | null;
    apiHostname: string;
    registryHostname: string;
    supportUrl: string | null;
    applicationTimeZone: string;
    departmentLevelLabels: string[];
    sentryDsn: string;
    environment: string;
    oidc: {
        hostname: string;
        realm: string;
        clientId: string;
    },
    moduleFlags: Array<'FORM' | 'PROCESS' | 'PORTAL'>,
    processNodeLimits: Record<string, number>;
    // Largest file in bytes that upload fields accept, 0 if unlimited. The backend enforces the limit regardless.
    maxAttachmentFileSizeInBytes: number;
    // System-wide limits for each file and for all files of one request (PROSUNA_MAX_UPLOAD_FILE and _TOTAL), -1 if unlimited.
    maxUploadFileSizeInBytes: number;
    maxUploadTotalSizeInBytes: number;
    // Limit of the storage provider for attachments, 0 if it sets none.
    maxAttachmentStorageProviderFileSizeInBytes: number;
};
