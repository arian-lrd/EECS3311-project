package ca.yorku.eecs3311.huntassist.testing.browser;

/** Shared discovery/execution policy for bounded classic search and content forms. */
final class ClassicFormPolicy {
    private ClassicFormPolicy() {}

    static final String INSPECT = """
            form => {
              const method = (form.getAttribute('method') || 'GET').trim().toUpperCase();
              const enctype = (form.enctype || '').toLowerCase();
              const target = (form.getAttribute('target') || '').toLowerCase();
              if (method !== 'POST' || enctype !== 'application/x-www-form-urlencoded'
                  || (target && target !== '_self')) return null;
              const action = new URL(form.getAttribute('action') || document.URL, document.baseURI);
              action.hash = '';
              const eligible = [], hiddenValues = [];
              const normalized = text => text.replace(/([a-z0-9])([A-Z])/g, '$1 $2').replace(/[_-]/g, ' ');
              for (const c of Array.from(form.elements)) {
                if (!c || c.disabled) continue;
                if (c.hasAttribute('formaction') || c.hasAttribute('formmethod')) return null;
                if (!c.name) continue;
                const tag = (c.tagName || '').toLowerCase();
                const type = tag === 'input' ? (c.type || 'text').toLowerCase() : tag;
                if (type === 'hidden') {
                  if (!/(?:^|[^a-z0-9])(csrf|xsrf|token|nonce|signature)(?:$|[^a-z0-9])/i.test(normalized(c.name))) return null;
                  hiddenValues.push(String(c.value || '')); continue;
                }
                if (['submit','button','reset','image'].includes(type)) continue;
                if (!((tag === 'input' && ['text','search','url'].includes(type)) || tag === 'textarea')) return null;
                eligible.push({name:c.name, type});
              }
              if (eligible.length !== 1) return null;
              const field = eligible[0];
              const description = normalized([action.pathname, form.id, form.getAttribute('name') || '',
                form.getAttribute('aria-label') || '', form.textContent || '', field.name].join(' '));
              const forbidden = /(?:^|[^a-z0-9])(login|signin|register|delete|remove|email|upload|cart|checkout|order|payment|subscribe|newsletter|contact|invite|reset|confirm|admin|profile|password|account)(?:$|[^a-z0-9])/i;
              if (forbidden.test(description)) return null;
              const stored = field.type === 'textarea'
                && /^(message|comment|review|content|body|post|text)$/i.test(field.name);
              const search = /(?:^|[^a-z0-9])(search|query|lookup|filter|preview|validate|find)(?:$|[^a-z0-9])/i.test(description)
                && !/(?:^|[^a-z0-9])(save|create|update|comment|message)(?:$|[^a-z0-9])/i.test(description);
              if (!search && !stored) return null;
              return {parameter:field.name, stored:!search && stored, action:action.href, hiddenValues};
            }
            """;
}
