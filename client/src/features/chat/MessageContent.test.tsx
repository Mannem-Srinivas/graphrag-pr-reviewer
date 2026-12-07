import { render, screen } from '@testing-library/react';
import { MessageContent } from './MessageContent';
import { githubUrl, parseCitation } from './citations';

describe('MessageContent', () => {
  const linkFor = (c: { filePath: string; startLine: number }) => `https://gh/${c.filePath}#L${c.startLine}`;

  it('links citations and flags unverified ones', () => {
    render(
      <MessageContent
        text={'Totals are computed in `src/Order.java:12` and src/Cart.java:40-44.\n\nAlso **Fake.java:9**.'}
        citations={[
          { filePath: 'src/Order.java', startLine: 12, endLine: 12, verified: true },
          { filePath: 'src/Cart.java', startLine: 40, endLine: 44, verified: false },
        ]}
        linkFor={linkFor}
      />,
    );

    expect(screen.getByRole('link', { name: 'src/Order.java:12' })).toHaveAttribute('href', 'https://gh/src/Order.java#L12');
    const unverified = screen.getByRole('link', { name: /src\/Cart.java:40-44/ });
    expect(unverified).toHaveTextContent('⚠');
    expect(unverified).toHaveAttribute('title', expect.stringContaining('Not found'));
  });

  it('renders fenced code as text, never as HTML', () => {
    const { container } = render(
      <MessageContent text={'Before\n```java\nint x = 1; <script>alert(1)</script>\n```\nAfter'} linkFor={() => null} />,
    );
    expect(container.querySelector('pre')).toHaveTextContent('int x = 1; <script>alert(1)</script>');
    expect(container.querySelector('script')).toBeNull();
  });
});

describe('citations', () => {
  it('parses and builds pinned GitHub links using the full source path', () => {
    const ref = parseCitation('Order.java:3-5')!;
    expect(ref).toEqual({ filePath: 'Order.java', startLine: 3, endLine: 5 });
    expect(githubUrl('https://github.com/acme/shop', 'abc123', ref, ['src/main/java/acme/Order.java'])).toBe(
      'https://github.com/acme/shop/blob/abc123/src/main/java/acme/Order.java#L3-L5',
    );
    expect(parseCitation('not a citation')).toBeNull();
  });
});
