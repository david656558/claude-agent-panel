// ---------- Markdown: everything is escaped first, then a fixed set of tags is added ----------
const escapeHtml = text => String(text).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const KEYWORDS = 'abstract and as async await begin break case catch class const continue def default defer do elif else elsif end ensure enum except export extends false final finally fn for from fun func function if implements import in interface is let loop match module mut new next nil none not null object or override package pass private protected public raise require rescue return self static struct super switch then this throw trait true try type undefined unless until use val var void when where while with yield'.split(' ');
const TOKEN = new RegExp(String.raw`("(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)*'|` + '`(?:[^`\\\\]|\\\\.)*`' + String.raw`)|((?:^|(?<=\s))#.*$|\/\/.*$|\/\*[\s\S]*?\*\/)|\b(\d[\d_.]*)\b|\b(${KEYWORDS.join('|')})\b`, 'gm');

function highlight(code) {
  let html = '', at = 0;
  for (const match of code.matchAll(TOKEN)) {
    const kind = match[1] ? 's' : match[2] ? 'c' : match[3] ? 'n' : 'k';
    html += escapeHtml(code.slice(at, match.index)) + `<span class="${kind}">${escapeHtml(match[0])}</span>`;
    at = match.index + match[0].length;
  }
  return html + escapeHtml(code.slice(at));
}

/** The web addresses in plain text. A stop or a bracket after an address belongs to the sentence around it. */
function linksIn(text) {
  return [...text.matchAll(/https?:\/\/[^\s<>"'`«»“”]+/gi)].map(match => {
    let url = match[0];
    while (/[.,;:!?…*]$/.test(url) || (/[)\]}]$/.test(url) && url.split(url.at(-1)).length > url.split({ ')': '(', ']': '[', '}': '{' }[url.at(-1)]).length)) url = url.slice(0, -1);
    return { url, at: match.index, end: match.index + url.length };
  }).filter(({ url }) => /\/\/[^/]/.test(url));
}
/** Text that a person typed, as HTML: it stays as it is, and [link] draws the addresses in it. */
function withLinks(text, link) {
  let html = '', at = 0;
  for (const { url, end } of linksIn(text)) { html += escapeHtml(text.slice(at, end - url.length)) + link(escapeHtml(url)); at = end; }
  return html + escapeHtml(text.slice(at));
}

function inline(text) {
  const codes = [];
  return escapeHtml(text.replace(/`([^`\n]+)`/g, (_, code) => `\u0000${codes.push(code) - 1}\u0000`))
    .replace(/\[([^\]\n]+)\]\(([^)\s]+)\)/g, (_, label, url) => `<a href="#" data-link="${url}">${label}</a>`)
    .replace(/(^|[\s(*])(https?:\/\/[^\s<)]*[^\s<).,;:!?*])/g, (_, before, url) => `${before}<a href="#" data-link="${url}">${url}</a>`)
    .replace(/\*\*([^*\n]+)\*\*/g, '<strong>$1</strong>')
    .replace(/(^|[^\w*])\*([^*\s][^*\n]*)\*(?!\w)/g, '$1<em>$2</em>')
    .replace(/~~([^~\n]+)~~/g, '<del>$1</del>')
    .replace(/\u0000(\d+)\u0000/g, (_, index) => `<code>${escapeHtml(codes[index])}</code>`);
}

function markdown(source) {
  const lines = source.replace(/\u0000/g, '').split('\n'), out = [];
  const isBlock = line => /^\s*(```|#{1,6} |[-*+] |\d+[.)] |>|\|)/.test(line);
  const cells = line => line.trim().replace(/^\||\|$/g, '').split(/(?<!\\)\|/).map(cell => inline(cell.trim().replace(/\\\|/g, '|')));
  for (let i = 0; i < lines.length;) {
    const line = lines[i];
    let match;
    if ((match = line.match(/^(\s*)(`{3,})(.*)$/))) {
      const code = [];
      for (i++; i < lines.length && !(lines[i].trim().startsWith(match[2]) && !lines[i].trim().replace(/`/g, '')); i++) code.push(lines[i].startsWith(match[1]) ? lines[i].slice(match[1].length) : lines[i]);
      i++;
      out.push(`<div class="codeblock"><pre><code>${highlight(code.join('\n'))}</code></pre><button type="button" data-copy data-t="copy">${t('copy')}</button></div>`);
    } else if ((match = line.match(/^#{1,6} +(.*)$/))) { out.push(`<h3>${inline(match[1])}</h3>`); i++; }
    else if (/^\s*([-*_])(\s*\1){2,}\s*$/.test(line)) { out.push('<hr>'); i++; }
    else if (/^\s*\|/.test(line) && /^\s*\|?[\s:|-]+\|[\s:|-]*$/.test(lines[i + 1] || '')) {
      const head = cells(line), rows = [];
      for (i += 2; i < lines.length && /^\s*\|/.test(lines[i]); i++) rows.push(cells(lines[i]));
      out.push(`<div class="table"><table><tr>${head.map(c => `<th>${c}</th>`).join('')}</tr>${rows.map(r => `<tr>${r.map(c => `<td>${c}</td>`).join('')}</tr>`).join('')}</table></div>`);
    } else if (/^\s*>/.test(line)) {
      const quote = [];
      for (; i < lines.length && /^\s*>/.test(lines[i]); i++) quote.push(lines[i].replace(/^\s*> ?/, ''));
      out.push(`<blockquote>${markdown(quote.join('\n'))}</blockquote>`);
    } else if ((match = line.match(/^(\s*)([-*+]|\d+[.)]) +/))) {
      const tag = /\d/.test(match[2]) ? 'ol' : 'ul', start = tag === 'ol' ? ` start="${parseInt(match[2], 10)}"` : '', indent = match[1].length, items = [];
      for (; i < lines.length; i++) {
        const item = lines[i].match(/^(\s*)([-*+]|\d+[.)]) +(.*)$/);
        if (item && item[1].length <= indent + 1) {
          if (/\d/.test(item[2]) !== (tag === 'ol')) break;
          items.push([item[3]]);
        } else if (/^\s+\S/.test(lines[i])) items.at(-1).push(lines[i].slice(Math.min(indent + match[2].length + 1, lines[i].search(/\S/))));
        else if (!lines[i].trim() && /^\s*([-*+]|\d+[.)]) |^\s{2,}\S/.test(lines[i + 1] || '')) items.at(-1).push('');
        else break;
      }
      out.push(`<${tag}${start}>${items.map(item => `<li>${item.length > 1 ? inline(item[0]) + markdown(item.slice(1).join('\n')) : inline(item[0])}</li>`).join('')}</${tag}>`);
    } else if (!line.trim()) i++;
    else {
      const paragraph = [line];
      for (i++; i < lines.length && lines[i].trim() && !isBlock(lines[i]); i++) paragraph.push(lines[i]);
      out.push(`<p>${paragraph.map(inline).join('<br>')}</p>`);
    }
  }
  return out.join('');
}
