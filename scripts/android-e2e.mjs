import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';

const apk = process.argv[2] ?? 'app/build/outputs/apk/e2e/app-e2e.apk';
const mode = process.argv[3] ?? 'all';
const adb = process.env.ADB ?? (process.env.ANDROID_HOME ? `${process.env.ANDROID_HOME}/platform-tools/adb` : 'adb');
const serial = process.env.ANDROID_SERIAL ??
    singleEmulator();
function singleEmulator() {
    const connected = execFileSync(adb, ['devices'], { encoding: 'utf8' });
    const emulators = [...connected.matchAll(/^(emulator-\d+)\s+device$/gm)];
    return emulators.length === 1 ? emulators[0][1] : undefined;
}
assert.match(serial ?? '', /^emulator-\d+$/, 'Select a disposable emulator with ANDROID_SERIAL');
const app = 'de.byte_artist.quickmemoplus.e2e';
const main = app + '/de.byte_artist.quickmemoplus.activity.MainActivity';
const runAdb = (timeout, ...args) => execFileSync(adb, ['-s', serial, ...args], {
    encoding: 'utf8', timeout, maxBuffer: 8 * 1024 * 1024,
}).trim();
const device = (...args) => runAdb(45_000, ...args);
const shell = (...args) => device('shell', ...args);
const key = (name) => shell('input', 'keyevent', name);
const tap = (x, y) => shell('input', 'tap', Math.round(x), Math.round(y));
const launch = () => shell('am', 'start', '-n', main, '-a', 'android.intent.action.MAIN',
    '-c', 'android.intent.category.LAUNCHER', '-f', '0x10200000');

async function prepareEmulator() {
    for (let attempt = 1; ; attempt++) {
        await until('Android system services did not become ready', () =>
            shell('getprop sys.boot_completed') === '1' &&
            shell('pm', 'path', 'android').startsWith('package:') &&
            shell('service', 'check', 'input').endsWith(': found') &&
            /^(0|1|null)$/.test(shell('settings', 'get', 'global', 'device_provisioned')));
        try {
            runAdb(120_000, 'install', '-r', apk);
            for (const setting of ['window_animation_scale', 'transition_animation_scale', 'animator_duration_scale']) {
                shell('settings', 'put', 'global', setting, '0');
            }
            shell('settings', 'put', 'secure', 'show_ime_with_hard_keyboard', '1');
            key('KEYCODE_WAKEUP');
            shell('wm dismiss-keyguard >/dev/null 2>&1 || input keyevent KEYCODE_MENU');
            return;
        } catch (error) {
            const output = error.stderr ?? '';
            const interrupted = error.code === 'ETIMEDOUT' ||
                /Broken pipe \(32\)|Can't find service:|before system providers are installed/.test(output);
            if (attempt === 3 || !interrupted) {
                throw error;
            }
            console.log('Android services were interrupted during emulator setup. Retrying.');
            await sleep(2000);
        }
    }
}

async function until(description, check, timeout = 35_000) {
    const end = Date.now() + timeout;
    let lastError;
    do {
        try {
            const result = await check();
            if (result) return result;
        } catch (error) {
            lastError = error;
        }
        await sleep(350);
    } while (Date.now() < end);
    throw new Error(description, { cause: lastError });
}

function hierarchy() {
    const file = '/data/local/tmp/quickmemo-e2e.xml';
    return shell(`rm -f ${file} && uiautomator dump ${file} >/dev/null && cat ${file}`);
}

function findNode(xml, label) {
    return [...xml.matchAll(/<node\b[^>]*>/g)].map(([node]) =>
        Object.fromEntries([...node.matchAll(/([\w-]+)="([^"]*)"/g)].map(([, key, value]) => [key, value])),
    ).find(node => [node.text, node['content-desc'], node['resource-id']?.split('/').at(-1)]
        .some(value => value?.toLowerCase() === label.toLowerCase()));
}

const node = label => until('Visible control missing: ' + label, () => findNode(hierarchy(), label));
const bounds = item => item.bounds.match(/\d+/g).map(Number);
function clickNode(item) {
    const [left, top, right, bottom] = bounds(item);
    tap((left + right) / 2, (top + bottom) / 2);
}
async function click(label) {
    clickNode(await node(label));
}

function imeVisible() {
    const state = shell('dumpsys', 'input_method');
    return /mInputShown=true/.test(state);
}

function focusedWindow() {
    return shell('dumpsys', 'window').match(/^\s*mCurrentFocus=Window\{([^\n]+)/m)?.[1];
}

async function goHome() {
    key('HOME');
    await until('Android did not move the note to the background', () => {
        const focus = focusedWindow();
        return focus && !focus.includes(app + '/');
    });
}

async function editor() {
    return until('Editor did not load', async () => {
        const pid = shell('pidof', app).split(/\s+/)[0];
        const port = device('forward', 'tcp:0', 'localabstract:webview_devtools_remote_' + pid);
        try {
            const pages = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
            const page = pages.find(page => page.url.endsWith('/editor.html'));
            if (page) return { id: page.id, url: page.webSocketDebuggerUrl, port };
        } catch {
            // The WebView is still starting.
        }
        device('forward', '--remove', 'tcp:' + port);
        return null;
    });
}

async function editorId() {
    const { id, port } = await editor();
    device('forward', '--remove', 'tcp:' + port);
    return id;
}

async function evaluate(expression, method = 'Runtime.evaluate', parameters = {}) {
    const { url, port } = await editor();
    const stopsRenderer = method === 'Page.crash' ||
        (method === 'Page.navigate' && parameters.url === 'chrome://crash');
    try {
        return await new Promise((resolve, reject) => {
            const socket = new WebSocket(url);
            const timeout = setTimeout(() => {
                socket.close();
                reject(new Error('WebView protocol timed out'));
            }, 10_000);
            function finish(callback, value) {
                clearTimeout(timeout);
                socket.close();
                callback(value);
            }
            socket.addEventListener('open', () => socket.send(JSON.stringify({
                id: 1, method, params: method === 'Runtime.evaluate' ? {
                    expression, returnByValue: true,
                } : parameters,
            })));
            socket.addEventListener('message', ({ data }) => {
                const message = JSON.parse(data);
                if (stopsRenderer && message.method === 'Inspector.detached') finish(resolve, true);
                if (message.id !== 1) return;
                const error = message.error ?? message.result.exceptionDetails;
                if (error) finish(reject, Object.assign(new Error(JSON.stringify(error)), { code: error.code }));
                else finish(resolve, message.result.result?.value);
            });
            socket.addEventListener('error', () => {
                if (stopsRenderer) finish(resolve, true);
                else finish(reject, new Error('WebView protocol connection failed'));
            });
        });
    } finally {
        device('forward', '--remove', 'tcp:' + port);
    }
}

const field = "document.getElementById('editor')";
const html = () => evaluate(field + '.innerHTML');
const expectEditor = (description, expression) => until(description, () => evaluate(expression));
async function seed(markup) {
    // Set a complete editor value, then use the real controls and persistence path.
    await evaluate(field + '.innerHTML = ' + JSON.stringify(markup));
}
async function insertText(value) {
    assert.equal(await evaluate("document.execCommand('insertText', false, " + JSON.stringify(value) + ')'), true);
}
async function selectAll() {
    await evaluate(`(() => {
        const editor = ${field};
        editor.focus();
        const range = document.createRange();
        range.selectNodeContents(editor);
        getSelection().removeAllRanges();
        getSelection().addRange(range);
    })()`);
}

async function openNote(label = 'New note') {
    await click(label);
    await expectEditor('Visible, editable note missing', `(() => {
        const editor = ${field};
        return !!editor && !editor.hasAttribute('aria-busy') && editor.isContentEditable &&
            editor.getClientRects().length > 0 &&
            getComputedStyle(editor).visibility === 'visible';
    })()`);
}
async function closeNote() {
    await click('Back to notes');
    await node('recycler_view');
}
async function editorTap() {
    const [left, top] = bounds(await node('memo_activity_linear_layout'));
    const [, , , toolbarBottom] = bounds(await node('editor_toolbar'));
    tap(left + 45, Math.max(top, toolbarBottom) + 35);
}

async function menu(group, action) {
    await click('More formatting');
    await click(group);
    await click(action);
}

async function freshApp() {
    // Only the separate test package is reset, always on an emulator.
    if (focusedWindow()?.includes(app + '/')) {
        await goHome();
    }
    shell('am', 'force-stop', app);
    assert.equal(shell('pm', 'clear', app), 'Success');
    // Completing task removal after a new launch can kill the new process.
    await until('Android did not finish removing the previous app task', () => {
        const tasks = shell('dumpsys', 'activity', 'activities', app).split('\n');
        const appStillInTask = tasks.some(line => {
            if (/^\s*\* Task(?:Record)?\{/.test(line)) {
                return line.match(/\bA=(?:\d+:)?([^\s}]+)/)?.[1] === app;
            }
            return /^\s*\* (?:Hist\s+#\d+:\s+)?ActivityRecord\{/.test(line) && line.includes(app + '/');
        });
        return !appStillInTask && shell('pidof ' + app + ' || true') === '';
    });
    launch();
}

async function inLandscape(toolbarId, check) {
    const autoRotation = shell('settings', 'get', 'system', 'accelerometer_rotation');
    const rotation = shell('settings', 'get', 'system', 'user_rotation');
    const portraitWidth = bounds(await node(toolbarId))[2];
    try {
        shell('settings', 'put', 'system', 'accelerometer_rotation', '0');
        shell('settings', 'put', 'system', 'user_rotation', '1');
        await until('Activity did not rotate', () => {
            const toolbar = findNode(hierarchy(), toolbarId);
            return toolbar && bounds(toolbar)[2] > portraitWidth;
        });
        await check();
    } finally {
        shell('settings', 'put', 'system', 'user_rotation', rotation === 'null' ? '0' : rotation);
        shell('settings', 'put', 'system', 'accelerometer_rotation', autoRotation === 'null' ? '0' : autoRotation);
    }
}

const functional = {
    async 'onboarding, keyboard, edit, save and reopen'() {
        await until('First-note onboarding missing', () => {
            const xml = hierarchy();
            return findNode(xml, 'Tap + to write your first note.') && findNode(xml, 'snackbar_action');
        });
        // Wait for the transient hint to clear before reading the button's touch bounds.
        await until('First-note hint did not dismiss', () => !findNode(hierarchy(), 'snackbar_action'));
        await openNote();
        await editorTap();
        await until('Android never showed the soft keyboard for the note', imeVisible);
        await insertText('KeyboardCheck');
        await expectEditor('Typed text missing from editor', field + ".innerText === 'KeyboardCheck'");
        key('BACK');
        await until('Keyboard did not close', () => !imeVisible());
        await editorTap();
        await until('Keyboard did not reopen', imeVisible);
        await closeNote();
        await openNote('KeyboardCheck');
        await expectEditor('Note did not survive reopening', field + ".innerText === 'KeyboardCheck'");
        await seed('EditedNote');
        await closeNote();
        await node('EditedNote');
        shell('am', 'force-stop', app);
        launch();
        await node('EditedNote');
        await openNote();
        await closeNote();
        assert.equal(await evaluateOverviewCount(), 1, 'Closing a blank note created another card');
    },
    async 'search, empty result, cancel deletion and confirm deletion'() {
        for (const value of ['FirstMemo', 'SecondMemo', 'ThirdMemo']) {
            await openNote();
            await seed(value);
            await closeNote();
            await node(value);
        }
        await click('Search notes');
        await click('search_src_text');
        shell('input', 'text', 'NoMatchingMemo');
        await node('No matching notes found.');
        await click('search_close_btn');
        await click('search_src_text');
        shell('input', 'text', 'SecondMemo');
        await node('SecondMemo');
        assert.equal(findNode(hierarchy(), 'FirstMemo'), undefined);
        if (imeVisible()) key('BACK');
        await click('Collapse');
        await node('FirstMemo');
        async function swipeCard() {
            const [left, top, right, bottom] = bounds(await node('ThirdMemo'));
            const y = Math.round((top + bottom) / 2);
            const start = Math.round(left + (right - left) * 0.78);
            const end = Math.round(left + (right - left) * 0.17);
            shell('input', 'swipe', start, y, end, y, 300);
            await node('Remove note?');
        }
        await swipeCard();
        await click('Cancel');
        await node('ThirdMemo');
        await swipeCard();
        await click('Remove');
        await until('Deleted card is still visible', () => !findNode(hierarchy(), 'ThirdMemo'));
        await node('FirstMemo');
    },
    async 'undo and redo are enabled only when available'() {
        const expectActions = (undo, redo) => until('Undo/redo buttons have the wrong state', () => {
            const xml = hierarchy();
            return findNode(xml, 'action_undo')?.enabled === String(undo) &&
                findNode(xml, 'action_redo')?.enabled === String(redo);
        });
        await openNote();
        await expectActions(false, false);
        await editorTap();
        await until('Editor keyboard missing', imeVisible);
        await insertText('UndoCheck');
        await expectEditor('Text missing before undo', field + ".innerText === 'UndoCheck'");
        await expectActions(true, false);
        await click('Undo');
        await expectEditor('Undo did not remove the text', field + ".innerText.trim() === ''");
        await expectActions(false, true);
        await click('Redo');
        await expectEditor('Redo did not restore the text', field + ".innerText === 'UndoCheck'");
        await expectActions(true, false);
        await click('Undo');
        await expectActions(false, true);
        await insertText('NewEdit');
        await expectEditor('The new edit did not appear', field + ".innerText === 'NewEdit'");
        await expectActions(true, false);
        await closeNote();
        await openNote('NewEdit');
        await expectActions(false, false);
    },
    async 'system back saves the note'() {
        await openNote();
        await seed('SystemBackNote');
        key('BACK');
        await node('recycler_view');
        await openNote('SystemBackNote');
        await expectEditor('System back lost the note', field + ".innerText === 'SystemBackNote'");
    },
    async 'search stays open with the same results after rotation'() {
        await openNote();
        await seed('RotationSearch');
        await closeNote();
        await click('Search notes');
        await click('search_src_text');
        shell('input', 'text', 'Rotation');
        await node('RotationSearch');
        await inLandscape('my_toolbar', async () => {
            assert.equal((await node('search_src_text')).text, 'Rotation');
            await node('RotationSearch');
        });
    },
};

function evaluateOverviewCount() {
    return [...hierarchy().matchAll(/:id\/txt_line1"/g)].length;
}

const formatting = [
    ['Set text bold', null, 'b,strong'],
    ['Set text italic', null, 'i,em'],
    ['Create bullet list', null, 'ul li'],
    ['Underline text', 'Text style', 'u'],
    ['Striketrough text', 'Text style', 'strike,s'],
    ['Subscript text', 'Text style', 'sub,[style*="vertical-align: sub"]'],
    ['Superscripe text', 'Text style', 'sup,[style*="vertical-align: super"]'],
    ...Array.from({ length: 6 }, (_, index) => [`Insert level ${index + 1} heading`, 'Headings', 'h' + (index + 1)]),
    ['Create numbered list', 'Insert', 'ol li'],
    ['insert block quote', 'Insert', 'blockquote'],
    ['Insert horizontal line', 'Insert', 'hr'],
];

functional['back returns from every formatting submenu'] = async () => {
    await openNote();
    await seed('FormattingCategories');
    await selectAll();
    await click('More formatting');
    for (const [category, action] of [
        ['Text style', 'Underline text'],
        ['Headings', 'Insert level 1 heading'],
        ['Paragraph', 'Align text center'],
        ['Insert', 'Insert image'],
    ]) {
        await click(category);
        const back = await node('Back');
        assert.ok(bounds(back)[1] < bounds(await node(action))[1], 'Back must be the first item');
        clickNode(back);
        await node('Text style');
    }
    await click('Text style');
    await click('Underline text');
    await expectEditor('Formatting selection did not apply',
        field + ".querySelector('u') !== null");
};

for (const [action, group, selector] of formatting) {
    functional['format: ' + action] = async () => {
        await openNote();
        await seed('FormattingCheck');
        await selectAll();
        if (group) await menu(group, action);
        else await click(action);
        try {
            await expectEditor(`No rendered ${selector} after ${action}`, field + '.querySelector(' + JSON.stringify(selector) + ') !== null');
        } catch (error) {
            console.error('Rendered note:', (await html()).slice(0, 500));
            throw error;
        }
        await closeNote();
        await openNote('txt_line1');
        await expectEditor(`Formatting did not persist after reopening: ${action}`,
            field + '.querySelector(' + JSON.stringify(selector) + ') !== null');
    };
}

functional['paragraph alignment, indentation and clear formatting'] = async () => {
    await openNote();
    for (const [action, value] of [['Align text center', 'center'], ['Align text right', 'right'], ['Align text left', 'left']]) {
        await seed('<div style="text-align: justify">Paragraph</div>');
        await selectAll();
        await menu('Paragraph', action);
        await expectEditor('Paragraph alignment missing: ' + value,
            field + '.firstElementChild.style.textAlign === ' + JSON.stringify(value));
    }
    await seed('Paragraph');
    await selectAll();
    await menu('Paragraph', 'Increase Intend');
    await expectEditor('Indentation not rendered', field + ".querySelector('blockquote') !== null");
    await selectAll();
    await menu('Paragraph', 'Decrease Intend');
    await expectEditor('Outdent did not remove the indentation', field + ".querySelector('blockquote') === null");
    await seed('<b>Paragraph</b>');
    await selectAll();
    await menu('Text style', 'Remove all formats from selection');
    await expectEditor('Bold formatting is still present', field + ".querySelector('b,strong') === null");
};

functional['foreground and background color dialogs'] = async () => {
    await openNote();
    for (const [action, property] of [['Set text color', 'color'], ['Set text background color', 'backgroundColor']]) {
        await seed('Color');
        await selectAll();
        await menu('Text style', action);
        await click('colorPickerBtnCancel');
        assert.equal(await html(), 'Color');
        await selectAll();
        await menu('Text style', action);
        await click('colorPicker');
        await click('colorPickerBtnOk');
        await expectEditor('Selected color not rendered: ' + property,
            'Array.prototype.some.call(' + field + '.querySelectorAll("[style],font"), function (element) { ' +
            'return !!element.style[' + JSON.stringify(property) + '] || ' +
            (property === 'color' ? 'element.hasAttribute("color")' : 'false') + '; })');
    }
};

functional['line swipe and reverse swipe'] = async () => {
    await openNote();
    await seed('Swipe this line of the note');
    const [left, top, right] = await pageCoordinates(`(() => {
        const range = document.createRange();
        range.selectNodeContents(${field});
        const rect = range.getBoundingClientRect();
        return [rect.left, (rect.top + rect.bottom) / 2, rect.right];
    })()`);
    const y = top;
    // Keep both ends inside the text and away from Android's system back gesture.
    const start = Math.round(left + (right - left) * 0.22);
    const end = Math.round(left + (right - left) * 0.82);
    shell('input', 'swipe', start, y, end, y, 350);
    await expectEditor('Swiped line was not crossed out', field + ".querySelector('[data-memo-line-done]') !== null");
    shell('input', 'swipe', end, y, start, y, 350);
    await expectEditor('Reverse swipe did not clear the strike', field + ".querySelector('[data-memo-line-done]') === null");
};

async function pageCoordinates(expression) {
    const [viewportX, viewportY, viewportRight, scale] = await evaluate(
        'Array.from(' + expression + ').concat(devicePixelRatio)');
    const [, , , toolbarBottom] = bounds(await node('editor_toolbar'));
    return [5 + viewportX * scale, toolbarBottom + 5 + viewportY * scale, 5 + viewportRight * scale];
}

async function tapCheckbox() {
    const [x, y] = await pageCoordinates(`(() => {
        const rect = ${field}.querySelector('input[type="checkbox"]').getBoundingClientRect();
        return [rect.left + rect.width / 2, rect.top + rect.height / 2, 0];
    })()`);
    tap(x, y);
}

functional['backgrounding and rotating retain the current draft'] = async () => {
    await openNote();
    await editorTap();
    await until('Editor keyboard missing', imeVisible);
    await insertText('LifecycleNote');
    await expectEditor('Draft text missing', field + ".innerText === 'LifecycleNote'");
    await goHome();
    launch();
    await node('editor_toolbar');
    await expectEditor('Backgrounding lost the active draft', field + ".innerText === 'LifecycleNote'");
    await inLandscape('editor_toolbar', async () => {
        await expectEditor('Rotation lost the active draft', field + ".innerText === 'LifecycleNote'");
    });
};

functional['large gallery scrolls and opens the correct card'] = async () => {
    for (let index = 1; index <= 6; index++) {
        await openNote();
        await seed('GalleryMemo' + index + '<br>' + 'More text<br>'.repeat(index + 12));
        await closeNote();
        await until('Saved card missing: GalleryMemo' + index,
            () => hierarchy().includes('text="GalleryMemo' + index + '&#10;'));
    }
    const newest = await node('txt_line1');
    assert.ok(newest.text.startsWith('GalleryMemo6'), 'Newest memo was not displayed first');
    const [left, top, right, bottom] = bounds(await node('recycler_view'));
    const x = Math.round(left + (right - left) * 0.3);
    const start = Math.round(top + (bottom - top) * 0.85);
    const end = Math.round(top + (bottom - top) * 0.2);
    const oldest = await until('Oldest memo cannot be reached by scrolling', () => {
        const card = [...hierarchy().matchAll(/<node\b[^>]*text="GalleryMemo1[^"]*"[^>]*>/g)]
            .map(([markup]) => findNode(markup, 'txt_line1')).find(Boolean);
        if (card) return card;
        shell('input', 'swipe', x, start, x, end, 300);
        return null;
    });
    const [cardLeft, cardTop, cardRight, cardBottom] = bounds(oldest);
    tap((cardLeft + cardRight) / 2, (cardTop + cardBottom) / 2);
    await expectEditor('Gallery opened the wrong memo', field + ".innerText.indexOf('GalleryMemo1') === 0");
};

async function urlDialog(action, url, label) {
    await menu('Insert', action);
    await click('edit_url');
    // Set each field with one complete value.
    shell('input', 'text', url);
    await click('edit_name');
    shell('input', 'text', label);
    if (imeVisible()) key('BACK');
    await click('btn_ok');
}

functional['insert link and cancel the image dialog'] = async () => {
    await openNote();
    await seed('Start');
    await selectAll();
    await urlDialog('Insert link', 'https://example.com', 'Example');
    await expectEditor('Inserted link missing', field + ".querySelector('a[href=\"https://example.com\"][title=\"Example\"]') !== null");
    const original = await html();
    await menu('Insert', 'Insert image');
    await click('btn_cancel');
    assert.equal(await html(), original, 'Cancel changed the note');
};

functional['insert checkbox at the cursor and persist both states'] = async () => {
    await openNote();
    await seed('CheckboxMemoLeftRight');
    await evaluate(`(() => {
        const editor = ${field};
        editor.focus();
        getSelection().collapse(editor.firstChild, 'CheckboxMemoLeft'.length);
    })()`);
    const checked = field + '.querySelector(\'input[type="checkbox"]:checked\') !== null';
    const unchecked = field + '.querySelector(\'input[type="checkbox"]:not(:checked)\') !== null';
    const atCursor = `(() => {
        const checkbox = ${field}.querySelector('input[type="checkbox"]');
        return checkbox && !checkbox.checked &&
            checkbox.previousSibling && checkbox.previousSibling.textContent === 'CheckboxMemoLeft' &&
            checkbox.nextSibling && checkbox.nextSibling.textContent === 'Right';
    })()`;
    await menu('Insert', 'Checkbox');
    await expectEditor('Unchecked checkbox missing at the cursor', atCursor);
    await click('Undo');
    await expectEditor('Undo did not remove the checkbox and restore the text',
        field + '.innerHTML === "CheckboxMemoLeftRight"');
    await click('Redo');
    await expectEditor('Redo did not restore the checkbox at the cursor', atCursor);

    await tapCheckbox();
    await expectEditor('Checkbox did not toggle on', checked);
    await tapCheckbox();
    await expectEditor('Checkbox did not toggle off', atCursor);
    await click('Undo');
    await expectEditor('Undo did not restore the checked state', checked);
    await click('Undo');
    await expectEditor('Undo did not restore the unchecked state', atCursor);
    await click('Undo');
    await expectEditor('Undo did not remove the inserted checkbox after undoing both toggles',
        field + '.innerHTML === "CheckboxMemoLeftRight"');
    await click('Redo');
    await expectEditor('Redo did not reinsert the unchecked checkbox', atCursor);
    await click('Redo');
    await expectEditor('Redo did not restore the checked state', checked);
    await click('Redo');
    await expectEditor('Redo did not restore the unchecked state', atCursor);

    await click('Undo');
    await expectEditor('Undo did not restore the checked state before saving', checked);
    await closeNote();
    await openNote('CheckboxMemoLeftRight');
    await expectEditor('Checked state was lost', checked);

    await tapCheckbox();
    await expectEditor('Checkbox did not toggle off', unchecked);
    await closeNote();
    await openNote('CheckboxMemoLeftRight');
    await expectEditor('Unchecked state or checkbox position was lost', atCursor);
};

functional['insert checkbox at the end without a cursor'] = async () => {
    await openNote();
    await seed('CheckboxAtEnd');
    assert.ok(await evaluate(`!getSelection().rangeCount ||
        !${field}.contains(getSelection().getRangeAt(0).startContainer)`),
        'The editor already has a cursor before insertion');
    await menu('Insert', 'Checkbox');
    await expectEditor('Unchecked checkbox missing at the end', `(() => {
        const checkbox = ${field}.querySelector('input[type="checkbox"]');
        return checkbox && !checkbox.checked && !checkbox.nextSibling &&
            checkbox.previousSibling && checkbox.previousSibling.textContent === 'CheckboxAtEnd';
    })()`);
};

async function expectImageFits() {
    await expectEditor('Image overflows the editor or is distorted', `(() => {
        const editor = ${field};
        const image = editor.querySelector('img');
        if (!image || !image.naturalWidth) return false;
        const frame = editor.getBoundingClientRect();
        const size = image.getBoundingClientRect();
        const style = getComputedStyle(editor);
        const available = editor.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight);
        const ratio = image.naturalHeight / image.naturalWidth;
        return size.width > 0 && size.left >= frame.left - 1 &&
            size.right <= Math.min(frame.right, document.documentElement.clientWidth) + 1 &&
            Math.abs(size.width - Math.min(image.naturalWidth, available)) <= 1 &&
            Math.abs(size.height - size.width * ratio) <= 1;
    })()`);
}

functional['insert a wide image and fit it after reopening and rotating'] = async () => {
    await openNote();
    await seed('Image');
    await selectAll();
    await urlDialog('Insert image', 'file:///android_asset/hintergrund_tafel_klein.png', 'BundledImage');
    await expectImageFits();
    await closeNote();
    await openNote('txt_line1');
    await expectImageFits();
    await inLandscape('editor_toolbar', expectImageFits);
};

const regressions = {
    async 'pinching keeps the editor at the original scale'() {
        await openNote();
        await seed('ZoomCheck');
        const viewportScale = 'window.visualViewport ? visualViewport.scale : document.documentElement.clientWidth / innerWidth';
        const initialScale = await evaluate(viewportScale);
        const [x, y] = await evaluate('[innerWidth / 2, innerHeight / 3]');
        await evaluate('', 'Input.synthesizePinchGesture', { x, y, scaleFactor: 1.6, gestureSourceType: 'touch' });
        await sleep(350);
        assert.ok(Math.abs((await evaluate(viewportScale)) - initialScale) < 0.01,
            'Pinching changed the editor scale');
    },
    async 'mixed formatting can be linked'() {
        await openNote();
        await seed('<b>abc</b> xyz');
        await evaluate(`(() => {
            const editor = ${field}, range = document.createRange();
            editor.focus();
            range.setStart(editor.firstChild.firstChild, 1);
            range.setEnd(editor.lastChild, 2);
            getSelection().removeAllRanges();
            getSelection().addRange(range);
        })()`);
        await urlDialog('Insert link', 'https://example.com', 'Example');
        await expectEditor('Mixed-format selection was not linked', field + ".querySelector('a') && " + field + ".querySelector('a').textContent === 'bc x'");
    },
    async 'legacy checkbox remains checked after reopening'() {
        await openNote();
        await seed('LegacyCheckbox <input type="checkbox">');
        await tapCheckbox();
        await expectEditor('Checkbox did not toggle', field + ".querySelector('input').checked");
        await closeNote();
        await openNote('txt_line1');
        await expectEditor('Checked state was lost', field + ".querySelector('input').checked");
        await tapCheckbox();
        await expectEditor('Checkbox could not be unchecked', '!' + field + ".querySelector('input').checked");
        await closeNote();
        await openNote('txt_line1');
        await expectEditor('Unchecked state was lost', '!' + field + ".querySelector('input').checked");
    },
    async 'very long note can be reopened'() {
        await openNote();
        await evaluate(field + '.textContent = "LargeMemo " + "sample ".repeat(80000)');
        await closeNote();
        const card = await node('txt_line1');
        assert.ok(card.text.startsWith('LargeMemo ') && card.text.length < 4096,
            'The gallery must expose a bounded preview instead of the full note');
        const [left, top, right, bottom] = bounds(card);
        const pid = shell('pidof', app);
        tap((left + right) / 2, (top + bottom) / 2);
        await sleep(1_000);
        assert.equal(shell('pidof ' + app + ' || true'), pid, 'Opening a very long note terminated the application');
        const complete = field + '.textContent === "LargeMemo " + "sample ".repeat(80000)';
        await expectEditor('Very long note could not be opened in full', complete);
        await inLandscape('editor_toolbar', async () => {
            await expectEditor('Rotating lost part of the very long note', complete);
        });
    },
    async 'application survives renderer termination'() {
        await openNote();
        await editorTap();
        await until('Editor keyboard missing before renderer crash', imeVisible);
        await insertText('RendererRecovery');
        await expectEditor('Draft text missing before renderer crash', field + ".innerText === 'RendererRecovery'");
        const pid = shell('pidof', app);
        const previousEditor = await editorId();
        try {
            await evaluate('', 'Page.crash');
        } catch (error) {
            if (error.code !== -32601) throw error;
            await evaluate('', 'Page.navigate', { url: 'chrome://crash' });
        }
        await until('The terminated WebView was not replaced', async () => await editorId() !== previousEditor);
        assert.equal(shell('pidof ' + app + ' || true'), pid, 'Renderer termination also terminated the application');
        await expectEditor('Recovered WebView did not restore the draft', field + ".innerText === 'RendererRecovery'");
        await closeNote();
        await openNote('RendererRecovery');
        await expectEditor('Recovered draft did not persist', field + ".innerText === 'RendererRecovery'");
    },
    async 'remote image can render'() {
        await openNote();
        await seed('RemoteImage');
        await selectAll();
        await urlDialog('Insert image', 'https://www.google.com/images/branding/googlelogo/2x/googlelogo_color_272x92dp.png', 'RemoteImage');
        await expectImageFits();
    },
};

assert.ok(['functional', 'regressions', 'all'].includes(mode), 'Choose functional, regressions or all');
const api = Number(shell('getprop', 'ro.build.version.sdk'));
console.log(`${serial} / API ${api}`);
await prepareEmulator();
const systemUiUnresponsive = () => /mCurrentFocus=.*Application Not Responding: com\.android\.systemui/
    .test(shell('dumpsys', 'window'));
if (systemUiUnresponsive()) {
    console.log('Closing the emulator’s System UI startup dialog.');
    try {
        await click('aerr_close');
        await until('Android System UI did not restart', () => !systemUiUnresponsive() &&
            shell('pidof', 'com.android.systemui') !== '');
    } catch (error) {
        console.error(error);
        process.exit(75);
    }
}
const tests = mode === 'functional' ? functional : mode === 'regressions' ? regressions : { ...functional, ...regressions };
const filter = new RegExp(process.env.E2E_FILTER ?? '', 'i');
const selected = Object.entries(tests).filter(([name]) => filter.test(name));
assert.ok(selected.length, 'E2E_FILTER did not match any cases');
const results = process.env.E2E_RESULTS ?? 'build/e2e/results';
mkdirSync(results, { recursive: true });
let failures = 0;
let skipped = 0;
for (const [name, run] of selected) {
    if (name === 'application survives renderer termination' && api < 26) {
        skipped++;
        console.log('SKIP ' + name + ' (Android added onRenderProcessGone in API 26)');
        continue;
    }
    try {
        await freshApp();
        await run();
        console.log('PASS ' + name);
    } catch (error) {
        failures++;
        console.error('FAIL ' + name, error);
        const file = results + '/' + serial + '-' + name.replace(/[^a-z0-9]+/gi, '-');
        try {
            writeFileSync(file + '.png', execFileSync(adb, ['-s', serial, 'exec-out', 'screencap', '-p'],
                { timeout: 10_000, maxBuffer: 8 * 1024 * 1024 }));
            writeFileSync(file + '.log', shell('logcat', '-d', '-t', '350'));
        } catch (diagnosticsError) {
            console.error('Could not capture emulator diagnostics:', diagnosticsError.message);
        }
    }
}
console.log(`${selected.length - failures - skipped}/${selected.length - skipped} E2E cases passed (${mode}, ${skipped} skipped)`);
process.exitCode = failures ? 1 : 0;
