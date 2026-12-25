// Developer tool: drives the running app in Chromium. Needs Playwright.   node frontend/e2e/ui_test.js http://127.0.0.1:8765 SCREENSHOT_FOLDER
const { chromium } = require("playwright");
const fs = require("fs"), path = require("path");
const base = process.argv[2] ?? "http://127.0.0.1:8765", shots = process.argv[3];
const script = fs.readFileSync(path.join(__dirname, "../../benchmarks/scripts/150_words.txt"), "utf8").trim();
let failed = 0;
const check = (name, ok, extra = "") => { console.log(`${ok ? "pass" : "FAIL"}  ${name}${extra ? `  (${extra})` : ""}`); if (!ok) failed++; };

(async () => {
  const browser = await chromium.launch({ args: ["--autoplay-policy=no-user-gesture-required"] });
  const page = await browser.newPage({ viewport: { width: 1440, height: 900 }, deviceScaleFactor: 2 });
  const problems = [], outside = [];
  page.on("console", (m) => m.type() === "error" && problems.push(m.text())); page.on("pageerror", (e) => problems.push(e.message));
  page.on("request", (r) => { if (!r.url().startsWith(base) && !/^(data|blob):/.test(r.url())) outside.push(r.url()); });
  const shot = (n) => shots && page.screenshot({ path: path.join(shots, `${n}.png`) });
  const state = () => page.evaluate(() => fetch("/api/health").then((r) => r.json()));

  await page.goto(base);
  const generate = page.getByRole("button", { name: /^Generate/ });
  await generate.waitFor();
  await page.getByRole("textbox", { name: "Script" }).fill("");
  check("Generate is off without text", await generate.isDisabled());
  check("Generate is visible without scrolling", (await generate.boundingBox()).y < 900 - 40);
  await page.getByRole("textbox", { name: "Script" }).fill(script);
  await page.getByRole("textbox", { name: "Title" }).fill("Rooftop bees");
  check("Words are counted", await page.getByText("158 words").isVisible());
  await page.getByLabel("Accent").selectOption("Australian");
  await page.getByText("Female", { exact: true }).first().click();
  const radios = page.getByRole("radio", { name: /Australian/ });
  check("Accent and type filters", (await radios.count()) === 1 && /Matilda/.test(await page.locator("aside label").filter({ hasText: "Australian" }).first().innerText()));
  await page.getByLabel("Accent").selectOption("British");
  await page.getByText("Emma", { exact: true }).click();
  await page.getByRole("button", { name: "Play a sample of Emma" }).click();
  await page.getByRole("button", { name: "Stop Emma" }).waitFor();
  check("A sample plays", true);
  await page.getByRole("button", { name: "Stop Emma" }).click();

  await page.getByRole("button", { name: "Preview first sentence" }).click();
  await page.getByRole("button", { name: "Stop", exact: true }).waitFor({ timeout: 30000 });
  check("Preview of the script plays", true);
  await page.getByRole("button", { name: "Stop", exact: true }).click();

  await generate.click();
  await page.getByText(/Speaking part [3-9] of/).waitFor({ timeout: 60000 });
  await page.getByText(/about .* left/).waitFor();
  await shot("generating");
  await page.reload();
  await page.getByText(/Speaking part \d+ of/).waitFor({ timeout: 10000 });
  check("Progress continues after a reload", true);
  await page.getByRole("button", { name: "Cancel" }).click();
  await page.getByText("The generation was cancelled.").waitFor({ timeout: 5000 });
  check("Cancel", (await state()).active_jobs.length === 0);

  const started = Date.now();
  await generate.click();
  const mp3 = page.getByRole("link", { name: /^MP3/ });
  await mp3.waitFor({ timeout: 120000 });
  check("158 words finished", true, `${((Date.now() - started) / 1000).toFixed(1)} s`);
  await shot("studio");
  const audio = page.locator("audio");
  await page.getByRole("button", { name: "Play Rooftop bees" }).click();
  await page.waitForTimeout(1500);
  const at = await audio.evaluate((a) => ({ t: a.currentTime, d: a.duration, paused: a.paused, error: a.error?.message }));
  check("The MP3 plays in the browser", at.t > 0.7 && !at.paused && at.d > 40, JSON.stringify(at));
  await page.getByRole("slider", { name: "Position" }).fill("30");
  check("Seeking", (await audio.evaluate((a) => a.currentTime)) >= 29.9);
  for (const [name, link, magic] of [["MP3", mp3, "ID3"], ["WAV", page.getByRole("link", { name: /^WAV/ }), "RIFF"]]) {
    const [download] = await Promise.all([page.waitForEvent("download"), link.click()]);
    const file = fs.readFileSync(await download.path());
    check(`${name} download`, file.subarray(0, magic.length).toString() === magic && download.suggestedFilename().endsWith(name.toLowerCase()), `${download.suggestedFilename()}, ${file.length} bytes`);
  }

  // Tamil
  const box = page.getByRole("textbox", { name: "Script" }), typed = "Vanakkam makkale! Innaiku oru semma topic pathi pesa porom. Office ku late ah ponen.";
  await box.fill("வணக்கம்! இன்று வானிலை மிகவும் அழகாக இருக்கிறது.");
  await page.getByRole("button", { name: "Use Meena (Thooya)" }).click();
  check("A Tamil script offers the Tamil voices", await page.getByRole("button", { name: "Use Meena (Thooya)" }).count() === 0);
  await page.getByText("Male", { exact: true }).first().click();
  await page.getByLabel("Accent").selectOption("Tamil, modern");
  await page.getByText("Kathir (Modern)", { exact: true }).click();
  await box.fill(typed);
  await page.getByRole("button", { name: "Show in Tamil letters" }).click();
  await page.waitForFunction(() => document.querySelector("textarea").value.includes("ஆபீஸுக்கு லேட்டா போனேன்"));
  await shot("tamil");
  await page.getByRole("button", { name: "Back to my text" }).click();
  check("Tunglish is shown in Tamil letters and back", await box.inputValue() === typed);
  await page.getByRole("textbox", { name: "Title" }).fill("Tunglish");
  await generate.click();
  await page.getByRole("button", { name: "Play Tunglish" }).waitFor({ timeout: 60000 });
  check("Tunglish is spoken", true);

  await page.getByRole("link", { name: "Voices" }).click();
  await page.getByRole("searchbox", { name: "Search voices" }).fill("aus male");
  await page.getByText("2 voices").waitFor();
  check("Voice search", true);
  await page.getByRole("button", { name: "Favourite: Angus" }).click();
  await page.getByRole("button", { name: "Favourites", exact: true }).click();
  await page.getByText("1 voice", { exact: true }).waitFor();
  check("Favourites", true);
  await page.getByRole("button", { name: "Favourite: Angus" }).click();
  await page.getByRole("button", { name: "Favourites", exact: true }).click();
  await page.getByRole("searchbox", { name: "Search voices" }).fill("");
  await shot("voices");
  await page.getByRole("searchbox", { name: "Search voices" }).fill("angus");
  await page.getByRole("button", { name: "Use" }).click();
  await generate.waitFor();
  check("A voice from the library is chosen in the studio", await page.getByRole("radio", { name: /Angus/ }).isChecked());

  await page.getByRole("link", { name: "Models" }).click();
  const kokoro = page.getByRole("listitem").filter({ has: page.getByRole("heading", { name: /Piper VCTK/ }) });
  await kokoro.getByRole("button", { name: "Verify" }).click();
  await page.getByText("All files are intact.").waitFor({ timeout: 15000 });
  check("Model check", true);
  await kokoro.getByRole("button", { name: "Delete" }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Keep" }).click();
  check("Deleting a model asks first", await kokoro.getByRole("button", { name: "Verify" }).isVisible());
  check("The included Tamil model cannot be deleted", await page.getByRole("listitem").filter({ has: page.getByRole("heading", { name: /Tamil/ }) }).getByRole("button", { name: "Delete" }).count() === 0);
  await shot("models");

  await page.getByRole("link", { name: "History" }).click();
  await page.getByRole("heading", { name: "Rooftop bees" }).first().waitFor();
  await shot("history");
  const before = await page.getByRole("heading", { name: "Rooftop bees" }).count();
  await page.getByRole("button", { name: "Delete Rooftop bees" }).first().click();
  await page.getByRole("dialog").getByRole("button", { name: "Delete" }).click();
  await page.waitForFunction((n) => [...document.querySelectorAll("h2")].filter((h) => h.textContent === "Rooftop bees").length === n - 1, before);
  check("History shows and deletes recordings", true);

  await page.getByRole("link", { name: "Settings" }).click();
  await page.getByText("ONNX Runtime 1").waitFor();
  await shot("settings");
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(base);
  await generate.waitFor();
  check("No sideways scrolling on a narrow window", await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
  check("No errors in the console", problems.length === 0, problems.slice(0, 3).join(" | "));
  check("No request leaves this computer", outside.length === 0, outside.slice(0, 3).join(" "));
  await browser.close();
  console.log(failed ? `${failed} FAILED` : "all passed");
  process.exit(failed ? 1 : 0);
})().catch((e) => { console.log("FAIL ", e.message); process.exit(1); });
