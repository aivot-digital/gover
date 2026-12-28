import {SortOrder} from '../components/generic-list/generic-list-props';
import {Page} from '../models/dtos/page';
import {BaseApiService} from './base-api-service';
import {listAllAsSinglePage} from '../utils/page-utils';

const LIST_ALL_PAGE_SIZE = 999;

export abstract class BaseReadApiService<ListRes, DetailsRes, Id, Filter, SortFields = keyof DetailsRes extends string ? keyof DetailsRes : never> extends BaseApiService {
    protected readonly path: string;

    protected constructor(path: string) {
        super();
        this.path = path;
    }

    public buildPath(id: Id): string {
        return `${this.path}${id}/`;
    }

    public async listAll(filters?: Partial<Filter>) {
        return await listAllAsSinglePage((page) => this.list(page, LIST_ALL_PAGE_SIZE, undefined, undefined, filters));
    }

    public async listAllOrdered(
        sort?: SortFields | SortFields[],
        order?: SortOrder,
        filters?: Partial<Filter>,
    ) {
        return await listAllAsSinglePage((page) => this.list(page, LIST_ALL_PAGE_SIZE, sort, order, filters));
    }

    public async list(
        page: number,
        limit: number,
        sort?: SortFields | SortFields[],
        order?: SortOrder,
        filters?: Partial<Filter>,
    ): Promise<Page<ListRes>> {
        return await this.get<Page<ListRes>>(this.path, {
            query: {
                page,
                size: limit,
                sort: sort != null && order != null ? (Array.isArray(sort) ? sort.map(s => `${s},${order}`) : `${sort},${order}`) : undefined,
                ...filters,
            },
        });
    }

    public async retrieve(id: Id): Promise<DetailsRes> {
        return await this.get<DetailsRes>(this.buildPath(id), {});
    }

    public abstract initialize(): DetailsRes;
}
