(function (window) {
    'use strict';

    const Cero = window.Cero = window.Cero || {};

    // Content of assets/lang, added by tools/pack.py. Adding a language only takes a new file there.
    const DICTS = '<% languages %>';

    const SUPPORTED_LANGS = Object.keys(DICTS);
    const DEFAULT_LANG = 'en-us';

    // Also accepts another region, or only the language: "fr" gives "fr-fr".
    function resolveLang(lang) {
        const wanted = String(lang || '').toLowerCase();
        return SUPPORTED_LANGS.find((code) => code === wanted)
            || SUPPORTED_LANGS.find((code) => code.split('-')[0] === wanted.split('-')[0])
            || DEFAULT_LANG;
    }

    let currentLang = DEFAULT_LANG;
    let dict = DICTS[DEFAULT_LANG];

    function detectBrowserLang() {
        return resolveLang(navigator.language || navigator.userLanguage);
    }

    function resolveKey(obj, key) {
        return key.split('.').reduce((o, k) => (o && o[k] !== undefined ? o[k] : undefined), obj);
    }

    function t(key, fallback) {
        const val = resolveKey(dict, key);
        if (typeof val === 'string') return val;
        return fallback !== undefined ? fallback : key;
    }

    function applyTranslations(root) {
        const scope = root || document;

        scope.querySelectorAll('[data-i18n]').forEach((el) => {
            const val = resolveKey(dict, el.getAttribute('data-i18n'));
            if (typeof val === 'string') el.textContent = val;
        });

        scope.querySelectorAll('[data-i18n-placeholder]').forEach((el) => {
            const val = resolveKey(dict, el.getAttribute('data-i18n-placeholder'));
            if (typeof val === 'string') el.setAttribute('placeholder', val);
        });

        scope.querySelectorAll('[data-i18n-title]').forEach((el) => {
            const val = resolveKey(dict, el.getAttribute('data-i18n-title'));
            if (typeof val === 'string') el.setAttribute('title', val);
        });

        scope.querySelectorAll('[data-i18n-aria]').forEach((el) => {
            const val = resolveKey(dict, el.getAttribute('data-i18n-aria'));
            if (typeof val === 'string') el.setAttribute('aria-label', val);
        });

        document.documentElement.setAttribute('lang', currentLang);
        document.dispatchEvent(new CustomEvent('cero:i18n-applied', { detail: { lang: currentLang } }));
    }

    function setLanguage(lang, persist) {
        lang = resolveLang(lang);

        currentLang = lang;
        dict = DICTS[lang];
        applyTranslations();

        if (persist !== false && window.save_settings) {
            window.save_settings({ lang: lang });
        }

        const select = document.getElementById('langSelect');
        if (select && !select.options.length) {
            SUPPORTED_LANGS.forEach((code) => select.add(new Option(DICTS[code].name, code)));
        }
        if (select && select.value !== lang) select.value = lang;
    }

    async function init() {
        let lang = DEFAULT_LANG;
        try {
            if (window.get_settings) {
                const s = await window.get_settings();
                if (s && s.lang) lang = resolveLang(s.lang);
                else lang = detectBrowserLang();
            } else {
                lang = detectBrowserLang();
            }
        } catch (e) {
            lang = detectBrowserLang();
        }
        setLanguage(lang, false);
    }

    Cero.i18n = {
        t,
        setLanguage,
        applyTranslations,
        getLang: () => currentLang,
        supportedLangs: SUPPORTED_LANGS.slice(),
    };

    window.t = t;
    window.setLanguage = function (lang) { setLanguage(lang, true); };

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init);
    } else {
        init();
    }
})(window);