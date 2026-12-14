// Checks the promo video section: Spanish poster for Spanish, English for every other language,
// portrait on an upright phone, the format picker, and that a tap really plays the video.
//   node tools/web-video-check.mjs http://localhost:8000/ web-check
import puppeteer from "puppeteer-core";

const [base, out] = process.argv.slice(2);
const browser = await puppeteer.launch({
  executablePath: process.env.CHROME, headless: true, args: ["--no-sandbox", "--autoplay-policy=no-user-gesture-required"]
});
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
// [page language, width, height, expected video before and after tapping the other format]
const cases = [
  ["es", 1366, 900, "es-16x9", "es-9x16"],
  ["en", 412, 900, "en-9x16", "en-16x9"],
  ["fr", 1366, 900, "en-16x9", "en-9x16"],
  ["ar", 412, 900, "en-9x16", "en-16x9"]
];
let failed = 0;
const state = (page) => page.evaluate(() => {
  const v = document.getElementById("vid");
  const r = v.getBoundingClientRect();
  return {
    poster: v.querySelector("img").getAttribute("src"), dl: document.getElementById("vidDl").getAttribute("href"),
    box: [Math.round(r.width), Math.round(r.height)], scrollW: document.documentElement.scrollWidth, innerW: innerWidth
  };
});
for (const [lang, w, h, first, second] of cases) {
  const page = await browser.newPage();
  await page.setViewport({ width: w, height: h, deviceScaleFactor: 1 });
  await page.goto(`${base}?lang=${lang}`, { waitUntil: "networkidle0" });
  await sleep(400);
  await page.evaluate(() => document.getElementById("video").scrollIntoView());
  await sleep(600);
  const problems = [];
  let s = await state(page);
  if (!s.poster.endsWith(`poster-${first}.webp`) || !s.dl.endsWith(`promo-${first}.mp4`)) problems.push(`expected ${first}: ${s.poster} ${s.dl}`);
  if (s.scrollW > s.innerW) problems.push(`wider than the screen: ${s.scrollW} > ${s.innerW}`);
  await page.screenshot({ path: `${out}/video_${lang}_${w}.png` });
  await page.click(`#vidFmt [data-fmt="${second.slice(3)}"]`);
  await sleep(500);
  s = await state(page);
  if (!s.poster.endsWith(`poster-${second}.webp`)) problems.push(`after the picker expected ${second}: ${s.poster}`);
  const box = s.box;
  await page.click("#vid .play");
  await sleep(3000);
  const played = await page.evaluate(() => {
    const v = document.querySelector("#vid video");
    return v ? { t: v.currentTime, err: v.error && v.error.code, src: v.currentSrc, w: v.videoWidth, h: v.videoHeight } : null;
  });
  if (!played) problems.push("no player after the tap");
  else if (!(played.t > 0.5)) problems.push(`not playing: ${JSON.stringify(played)}`);
  await page.screenshot({ path: `${out}/video_${lang}_${w}_playing.png` });
  console.log(`${lang} ${w}x${h} ${first} -> ${second} box=${box} played=${JSON.stringify(played)} ${problems.join("; ") || "ok"}`);
  if (problems.length) failed++;
  await page.close();
}
await browser.close();
process.exit(failed ? 1 : 0);
