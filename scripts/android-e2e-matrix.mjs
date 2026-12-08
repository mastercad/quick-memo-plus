import { readFileSync } from 'node:fs';

const gradle = readFileSync(new URL('../app/build.gradle', import.meta.url), 'utf8');
const min = Number(gradle.match(/^\s*minSdk(?:Version)?\s*=?\s*(\d+)/m)?.[1]);
const target = Number(gradle.match(/^\s*targetSdk\s*=\s*(\d+)/m)?.[1]);
if (!Number.isInteger(min) || !Number.isInteger(target) || min < 24 || target < min || target > 37) {
    throw new Error('Review Android system-image availability for the configured SDK range');
}
const include = Array.from({ length: target - min + 1 }, (_, index) => {
    const api = min + index;
    return {
        api, image: api === 37 ? '37.0' : String(api),
        target: 'google_apis',
        arch: api === 27 ? 'x86' : 'x86_64',
    };
});
if (min <= 36 && target >= 36) {
    include.push({ api: 36, image: '36.1', target: 'google_apis', arch: 'x86_64' });
}
if (target === 37) {
    for (const image of ['37.1', '37.2']) {
        include.push({ api: 37, image, target: 'google_apis_ps16k', arch: 'x86_64' });
    }
}
console.log(JSON.stringify({ include }));
