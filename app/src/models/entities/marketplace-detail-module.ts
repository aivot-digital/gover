export interface MarketplaceDetailModule {
    id: string;
    organization: string | null;
    organization_id: string | null;
    title: string | null;
    description_short: string | null;
    is_public: boolean;
    current_version: string | null;
    datenfeld_id: string | null;
    description: string | null;
    recent_changes: string | null;
    versions: string[];
}
