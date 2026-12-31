import {LoadingProgress} from '../../../components/loading-overlay/loading-progress';
import {useAppSelector} from '../../../hooks/use-app-selector';
import {selectLoadingMessage} from '../../../slices/shell-slice';

export function ShellProgress() {
    const loadingMessage = useAppSelector(selectLoadingMessage);
    return <LoadingProgress loadingMessage={loadingMessage}/>;
}
