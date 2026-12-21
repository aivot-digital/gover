import {type SvgIconComponent} from '../types/svg-icon-component';

export interface StepIcon {
    id: string;
    def: SvgIconComponent,
    label: string;
    keywords?: string[];
}
