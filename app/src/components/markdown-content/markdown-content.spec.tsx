import React from 'react';
import {Box, ThemeProvider} from '@mui/material';
import {getContrastRatio} from '@mui/material/styles';
import {render, screen} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {describe, expect, it, vi} from 'vitest';
import {BaseTheme} from '../../theming/base-theme';
import {createDefaultAppTheme} from '../../theming/themes';
import {MarkdownContent} from './markdown-content';
import {copyToClipboardText} from '../../utils/copy-to-clipboard';

vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../../utils/copy-to-clipboard', () => ({copyToClipboardText: vi.fn().mockResolvedValue(true)}));

describe('MarkdownContent', () => {
    it('places opt-in headings below an enclosing title and caps their semantic level', () => {
        render(<MarkdownContent headingBaseLevel={3}
                                markdown={'# Beschreibung\n\n## Beispiel\n\n### Details\n\n#### Hinweis\n\n###### Fußnote'}/>);

        expect(screen.getByRole('heading', {
            name: 'Beschreibung',
            level: 3,
        })).toBeInTheDocument();
        expect(screen.getByRole('heading', {
            name: 'Beispiel',
            level: 4,
        })).toBeInTheDocument();
        expect(screen.getByRole('heading', {
            name: 'Details',
            level: 5,
        })).toBeInTheDocument();
        expect(screen.getByRole('heading', {
            name: 'Hinweis',
            level: 6,
        })).toBeInTheDocument();
        expect(screen.getByRole('heading', {
            name: 'Fußnote',
            level: 6,
        })).toBeInTheDocument();
    });

    it('preserves original heading levels without an enclosing heading configuration', () => {
        render(<MarkdownContent markdown={'# Titel\n\n## Abschnitt'}/>);

        expect(screen.getByRole('heading', {
            name: 'Titel',
            level: 1,
        })).toBeInTheDocument();
        expect(screen.getByRole('heading', {
            name: 'Abschnitt',
            level: 2,
        })).toBeInTheDocument();
    });

    it.each(['light', 'dark'] as const)('keeps inline and block code readable in %s mode', (mode) => {
        const theme = createDefaultAppTheme(BaseTheme, mode);
        const {container} = render(
            <ThemeProvider theme={theme}>
                <Box sx={{
                    color: 'text.secondary',
                    bgcolor: 'background.paper',
                }}>
                    <MarkdownContent markdown={'Use `GET`.\n\n```sh\ncurl --request GET\n```'}/>
                </Box>
            </ThemeProvider>,
        );

        const inlineCode = screen.getByText('GET');
        const pre = container.querySelector('pre')!;
        const blockCode = pre.querySelector('code')!;

        for (const element of [inlineCode, pre]) {
            expect(element).toHaveStyle({
                color: theme.palette.text.primary,
                backgroundColor: theme.palette.background.default,
            });
            const style = window.getComputedStyle(element);
            expect(getContrastRatio(style.color, style.backgroundColor)).toBeGreaterThanOrEqual(4.5);
        }

        expect(blockCode).toHaveStyle({
            color: theme.palette.text.primary,
            backgroundColor: 'rgba(0, 0, 0, 0)',
            padding: '0px',
        });
    });

    it('allows long inline values to wrap without changing their content', () => {
        const key = 'test-key-'.repeat(30);
        render(<MarkdownContent markdown={`Use the key \`${key}\`.`}/>);

        const code = screen.getByText(key);
        expect(code.tagName).toBe('CODE');
        expect(code.textContent).toBe(key);
        expect(code).toHaveStyle({
            overflowWrap: 'anywhere',
            wordBreak: 'normal',
        });
        expect(screen.queryByRole('button', {name: 'Codeblock kopieren'})).not.toBeInTheDocument();
    });

    it('preserves code block whitespace and special characters while allowing horizontal scrolling', () => {
        const command = [
            'curl \\',
            '  --url "https://example.org/hook/?first=1&second=2" \\',
            '  --data \'<root>value</root>\'',
        ].join('\n');
        const {container} = render(<MarkdownContent markdown={`\`\`\`sh\n${command}\n\`\`\``}/>);

        const pre = container.querySelector('pre')!;
        const code = pre.querySelector('code')!;
        expect(code.textContent).toBe(`${command}\n`);
        expect(code.querySelector('root')).toBeNull();
        expect(pre).toHaveStyle({
            whiteSpace: 'pre',
            wordBreak: 'normal',
            overflowWrap: 'normal',
            overflowX: 'auto',
        });
        expect(code).toHaveStyle({overflowWrap: 'normal'});
        expect(screen.getByRole('button', {name: 'Codeblock kopieren'})).toBeEnabled();
    });

    it('copies the whole text of each code block', async () => {
        const address = 'https://example.test/?test-claim=test&token=a%2Bb';
        const example = '{\n  "name": "Muster"\n}';
        const markdown = `Verwenden Sie \`POST\`.\n\n\`\`\`text\n${address}\n\`\`\`\n\n\`\`\`json\n${example}\n\`\`\``;
        render(<MarkdownContent markdown={markdown}/>);

        const buttons = screen.getAllByRole('button', {name: 'Codeblock kopieren'});
        expect(buttons).toHaveLength(2);
        const user = userEvent.setup();
        await user.tab();
        expect(buttons[0]).toHaveFocus();
        await user.keyboard('{Enter}');
        await user.click(buttons[1]);
        expect(copyToClipboardText).toHaveBeenNthCalledWith(1, address);
        expect(copyToClipboardText).toHaveBeenNthCalledWith(2, example);
    });

    it('disables the copy button for an empty code block', () => {
        render(<MarkdownContent markdown={'```\n```'}/>);
        expect(screen.getByRole('button', {name: 'Codeblock kopieren'})).toBeDisabled();
    });

    it('keeps the copy tooltip out of the layout when it opens', async () => {
        render(<MarkdownContent markdown={'```text\nhttps://example.test\n```'}/>);

        await userEvent.hover(screen.getByRole('button', {name: 'Codeblock kopieren'}));
        expect(await screen.findByRole('tooltip')).toHaveStyle({position: 'fixed'});
    });
});
