(function () {
    window.Cero = window.Cero || {};
    window.Cero.config = {
        apiBase: 'http://www.arcadiafr.fr:3134',
        //apiBase: 'http://localhost:3134', // <-- this url is for test it in local like for developing
        wsUrl: 'ws://www.arcadiafr.fr:3134/ws'
        //wsUrl: 'ws://localhost:3134/ws' // <-- this url is for test it in local like for developing
    };
    // Versions offered in the Play tab (in-house loader). Instances are not limited.
    // Keep in sync with testVersions in agent/build.gradle.kts.
    window.Cero.config.playVersions = [
        '1.7.10', '1.8.9', '1.12.2', '1.14.4', '1.15.2', '1.16.5',
        '1.17.1', '1.18.2', '1.19.4', '1.20.1', '1.20.4', '1.21.1',
        '1.21.4', '1.21.11', '26.1', '26.2', '26.3', '26.4', '26.4.1'
    ];
})();

document.addEventListener('contextmenu', function (e) { e.preventDefault(); });
document.addEventListener('selectstart', function (e) {
    var t = e.target;
    if (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable) return;
    e.preventDefault();
}, true);
document.addEventListener('dragstart', function (e) {
    if (e.target.tagName === 'IMG') e.preventDefault();
}, true);
window.addEventListener('keydown', function (e) {
    var k = e.key.toLowerCase();
    var ctrl = e.ctrlKey || e.metaKey;
    if (ctrl && ['f','p','g','s','u','j','h','d','a'].includes(k)) e.preventDefault();
    if (['F3','F5','F7'].includes(e.key)) e.preventDefault();
    if (ctrl && e.shiftKey && k === 'r') e.preventDefault();
}, true);

window.logErr = function (context, error) {
    var msg = error instanceof Error ? error.message : (typeof error === 'string' ? error : JSON.stringify(error));
    console.error(context + ': ' + msg);
    if (error instanceof Error && error.stack) console.error(error.stack);
    return msg;
};
