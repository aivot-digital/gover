import {createContext} from 'react';
import {type ElementWithParents} from '../../../utils/flatten-elements';

export const NoCodeCalculationReferencesContext = createContext<readonly ElementWithParents[]>([]);
export const calculationReferencePrefix = 'calculation:';
export const calculationResultSourceLabel = 'Berechnungsergebnis verwenden';
export const calculationResultSourceDescription = 'Verwendet das Ergebnis einer Berechnung, die im selben Prozesselement vor der aktuellen Berechnung ausgeführt wird.';
