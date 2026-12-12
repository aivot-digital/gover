import {ProcessNodeWrite} from './process-node-entity';
import {DerivedRuntimeElementData} from '../../../models/element-data';

export interface ProcessNodeProblems {
    node: ProcessNodeWrite;
    problems: string[];
    elementProblems?: string[];
    commonErrors: Record<string, string[]>;
    derivedRuntimeElementData: DerivedRuntimeElementData;
}
