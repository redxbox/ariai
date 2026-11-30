(function () {
  'use strict';

  const escapeHtml = (value) => String(value ?? '').replace(/[&<>"']/g, (char) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
  })[char]);
  const safeUrl = (value) => /^https?:\/\//i.test(String(value || '')) || /^mailto:/i.test(String(value || ''));

  function createRenderer() {
    const renderer = new marked.Renderer();
    renderer.html = (html) => escapeHtml(html);
    renderer.link = (href, title, text) => {
      if (!safeUrl(href)) return text;
      const titleAttr = title ? ` title="${escapeHtml(title)}"` : '';
      return `<a href="${escapeHtml(href)}"${titleAttr}>${text}</a>`;
    };
    renderer.image = (_href, _title, alt) => `<span>[${escapeHtml(alt || 'image')}]</span>`;
    return renderer;
  }

  function prepareMarkdown(source) {
    return String(source || '').replace(
      /^```(?:latex|tex|math)\s*\r?\n([\s\S]*?)\r?\n```\s*$/gim,
      (_match, body) => `\n$$\n${body}\n$$\n`
    );
  }

  async function renderMermaid(container) {
    const blocks = Array.from(container.querySelectorAll('pre code.language-mermaid'));
    for (let index = 0; index < blocks.length; index += 1) {
      const code = blocks[index];
      const pre = code.closest('pre');
      if (!pre) continue;
      const host = document.createElement('div');
      host.className = 'mermaid-box';
      try {
        const result = await mermaid.render(`ariai-mermaid-${Date.now()}-${index}`, code.textContent || '');
        host.innerHTML = result.svg;
        pre.replaceWith(host);
      } catch (_error) {
        pre.classList.add('render-error');
      }
    }
  }

  window.renderMarkdown = async function (source, textColor, linkColor, fontSizePx) {
    const root = document.getElementById('content');
    if (!root) return;
    const safeColor = /^#[0-9a-f]{6}$/i.test(textColor) ? textColor : '#222222';
    const safeLinkColor = /^#[0-9a-f]{6}$/i.test(linkColor) ? linkColor : '#3A444B';
    const size = Math.max(12, Math.min(28, Number(fontSizePx) || 16));
    document.documentElement.style.setProperty('--reply-color', safeColor);
    document.documentElement.style.setProperty('--link-color', safeLinkColor);
    document.body.style.fontSize = `${size}px`;

    try {
      const markdown = prepareMarkdown(source);
      root.innerHTML = marked.parse(markdown, {
        gfm: true,
        breaks: true,
        renderer: createRenderer()
      });
      mermaid.initialize({
        startOnLoad: false,
        securityLevel: 'strict',
        theme: 'base',
        themeVariables: {
          background: '#FAFCFD', primaryColor: '#E6ECF0', primaryTextColor: '#12181C', primaryBorderColor: '#4B555C',
          secondaryColor: '#F1F6F9', tertiaryColor: '#FAFCFD', lineColor: '#4B555C', textColor: '#12181C',
          mainBkg: '#E6ECF0', nodeBorder: '#4B555C', clusterBkg: '#F1F6F9', clusterBorder: '#B7C2C9',
          titleColor: '#12181C', edgeLabelBackground: '#FAFCFD', noteBkgColor: '#F1F6F9', noteBorderColor: '#B7C2C9',
          actorBkg: '#E6ECF0', actorBorder: '#4B555C', actorLineColor: '#4B555C', signalColor: '#12181C',
          labelBoxBkgColor: '#E6ECF0', labelBoxBorderColor: '#4B555C', labelTextColor: '#12181C',
          loopTextColor: '#12181C', activationBkgColor: '#DDE4E9', activationBorderColor: '#4B555C',
          sectionBkgColor: '#E6ECF0', altSectionBkgColor: '#F1F6F9', taskBkgColor: '#E6ECF0', taskTextColor: '#12181C',
          doneTaskBkgColor: '#C5CED5', activeTaskBkgColor: '#8A949B', critBkgColor: '#12181C',
          cScale0: '#3A444B', cScale1: '#6A7379', cScale2: '#12181C', cScale3: '#8A949B', cScale4: '#4B555C', cScale5: '#A4ADB3', cScale6: '#2F363B', cScale7: '#C5CCD1', cScale8: '#1F272C', cScale9: '#7A848B', cScale10: '#56606A', cScale11: '#B7BFC5', pie0: '#3A444B', pie1: '#6A7379', pie2: '#12181C', pie3: '#8A949B', pie4: '#4B555C', pie5: '#A4ADB3', pie6: '#2F363B', pie7: '#C5CCD1', pie8: '#1F272C', pie9: '#7A848B', pie10: '#56606A', pie11: '#B7BFC5', pie12: '#12181C', git0: '#3A444B', gitInv0: '#FAFCFD', git1: '#6A7379', gitInv1: '#FAFCFD', git2: '#12181C', gitInv2: '#FAFCFD', git3: '#8A949B', gitInv3: '#FAFCFD', git4: '#4B555C', gitInv4: '#FAFCFD', git5: '#A4ADB3', gitInv5: '#FAFCFD', git6: '#2F363B', gitInv6: '#FAFCFD', git7: '#C5CCD1', gitInv7: '#FAFCFD', fillType0: '#E6ECF0', fillType1: '#DDE4E9', fillType2: '#D2DAE0', fillType3: '#C5CED5', fillType4: '#E9EEF1', fillType5: '#D8DFE4', fillType6: '#CBD3D9', fillType7: '#EDF2F5'
        },
        // Keep diagrams at their natural size so large charts scroll both ways
        // instead of being shrunk below readability.
        useMaxWidth: false,
        flowchart: { useMaxWidth: false },
        sequence: { useMaxWidth: false },
        class: { useMaxWidth: false },
        state: { useMaxWidth: false },
        er: { useMaxWidth: false },
        journey: { useMaxWidth: false },
        gantt: { useMaxWidth: false },
        pie: { useMaxWidth: false },
        quadrantChart: { useMaxWidth: false },
        requirement: { useMaxWidth: false },
        gitGraph: { useMaxWidth: false },
        mindmap: { useMaxWidth: false },
        timeline: { useMaxWidth: false },
        sankey: { useMaxWidth: false },
        block: { useMaxWidth: false },
        kanban: { useMaxWidth: false },
        architecture: { useMaxWidth: false }
      });
      await renderMermaid(root);
      renderMathInElement(root, {
        delimiters: [
          { left: '$$', right: '$$', display: true },
          { left: '\\[', right: '\\]', display: true },
          { left: '\\(', right: '\\)', display: false },
          { left: '$', right: '$', display: false }
        ],
        ignoredTags: ['script', 'noscript', 'style', 'textarea', 'pre', 'code'],
        throwOnError: false,
        strict: 'ignore'
      });
    } catch (_error) {
      root.textContent = String(source || '');
    }

    requestAnimationFrame(() => {
      setTimeout(() => {
        window.scrollTo(0, 0);
      }, 0);
    });
  };
})();
