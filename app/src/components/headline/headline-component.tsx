import {Typography} from '@mui/material';
import Balancer from 'react-wrap-balancer';

interface HeadlineProps {
    content: string;
    small: boolean;
    uppercase?: boolean;
    presentation?: {
        component: 'h2' | 'h3' | 'h4' | 'h5';
        fontSize: string;
        fontWeight: number;
        mt: number;
    };
}

export function HeadlineComponent({content, small, uppercase, presentation}: HeadlineProps) {
    const {component, ...style} = presentation ?? {
        component: 'h3',
        fontSize: small ? '1.125rem' : '1.25rem',
        margin: small ? '0.5rem 0' : '1.25rem 0 0.5rem',
    };
    return (
        <Typography
            variant={small ? 'h5' : 'h4'}
            component={component}
            className={"headline-component-content"}
            sx={{
                ...style,
                textTransform: uppercase ? "uppercase" : "none",
                maxWidth: '660px',
            }}
        >
            <Balancer>
                {content}
            </Balancer>
        </Typography>
    );
}
