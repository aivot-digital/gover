import {AssetsApiService} from '../../modules/assets/assets-api-service';
import {createApiPath} from '../../utils/url-path-utils';

const publicAssetKeyPattern = /^\/api\/public\/assets\/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})\/?$/;
const publicAssetFilePattern = /^\/api\/public\/assets\/\d+\/files\/.+$/;
const inlinePngPattern = /^data:image\/png;base64,[A-Za-z0-9+/]+={0,2}$/;

function getLocalAssetPath(src: string | null | undefined): string | undefined {
    if (typeof src !== 'string') {
        return undefined;
    }

    const apiOrigin = new URL(createApiPath('/'), window.location.origin).origin;
    try {
        const url = new URL(src.trim(), apiOrigin);
        if (url.origin === apiOrigin && !url.username && !url.password && !url.search && !url.hash) {
            return url.pathname;
        }
    } catch {
        // A stored value can predate validation of the image source.
    }
}

export function getImageAssetKey(src: string | null | undefined): string | null {
    const path = getLocalAssetPath(src);
    return path?.match(publicAssetKeyPattern)?.[1] ?? null;
}

export function resolveImageSource(src: string | null | undefined): string | undefined {
    const path = getLocalAssetPath(src);
    const key = path?.match(publicAssetKeyPattern)?.[1];
    if (key != null) {
        return AssetsApiService.useAssetLink(key);
    }
    // Older definitions can contain the file link copied from the asset's details.
    if (path != null && publicAssetFilePattern.test(path)) {
        return createApiPath(path);
    }

    // The payment preset renders its generated QR code through the same image view.
    return src != null && inlinePngPattern.test(src) ? src : undefined;
}
