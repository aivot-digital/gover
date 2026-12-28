export interface SystemConfigResponseDto {
    key: string;
    // Typed by the config definition: text for most configs, a boolean for checkbox configs, null when unset.
    value: string | boolean | null;
    publicConfig: boolean;
}