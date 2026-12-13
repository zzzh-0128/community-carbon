// Real local services are required: Start-Local.ps1, then Seed-LocalDemo.ps1.
const { test, before, after } = require("node:test");
const assert = require("node:assert/strict");
const { randomUUID } = require("node:crypto");
const { readFileSync } = require("node:fs");
const { resolve } = require("node:path");
const { chromium } = require("playwright-core");

const settings = JSON.parse(
  readFileSync(
    resolve(__dirname, "../../.local/settings.json"),
    "utf8",
  ).replace(/^\uFEFF/, ""),
);
const api = process.env.CARBON_API_ORIGIN || "http://127.0.0.1:8080";
const residentUrl = process.env.RESIDENT_URL || "http://127.0.0.1:5174";
let browser;
before(async () => {
  browser = await chromium.launch({
    executablePath:
      process.env.CHROME_PATH ||
      "C:/Program Files/Google/Chrome/Application/chrome.exe",
    headless: true,
  });
});
after(async () => {
  await browser?.close();
});

async function call(path, token = "", method = "GET", body) {
  const response = await fetch(api + "/api" + path, {
    method,
    headers: {
      ...(token ? { Authorization: "Bearer " + token } : {}),
      "Content-Type": "application/json",
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  assert.ok(response.ok, `${method} ${path}: ${response.status}`);
  return response.status === 204 ? null : response.json();
}
const button = (page, text) =>
  page
    .locator("uni-button")
    .filter({ hasText: new RegExp("^\\s*" + text + "\\s*$") });
async function fixture() {
  const owner = (
    await call("/sessions", "", "POST", {
      username: "demo_owner",
      password: settings.demoPassword,
    })
  ).token;
  const community = (await call("/me/admin-communities", owner)).find(
    (c) => c.name === "青禾演示社区",
  ).id;
  const username = "retry_" + randomUUID().replaceAll("-", "");
  const password = randomUUID();
  await call("/accounts", "", "POST", { username, password });
  const token = (await call("/sessions", "", "POST", { username, password }))
    .token;
  const application = await call(
    `/communities/${community}/member-applications`,
    token,
    "POST",
  );
  await call(
    `/admin/communities/${community}/member-applications/${application.id}/decision`,
    owner,
    "POST",
    { approved: true },
  );
  const membership = await call("/me/membership", token);
  await call("/admin/point-adjustments", owner, "POST", {
    communityId: community,
    membershipId: membership.membershipId,
    delta: 100,
    reason: "浏览器回归",
    requestId: randomUUID(),
  });
  const name = "回归奖品 " + randomUUID().slice(0, 8);
  const reward = await call(
    `/admin/communities/${community}/rewards`,
    owner,
    "POST",
    {
      name,
      description: "回归验证",
      points: 10,
      stock: 5,
      onShelf: true,
      instructions: "社区领取",
    },
  );
  const context = await browser.newContext({
    viewport: { width: 390, height: 844 },
    isMobile: true,
    hasTouch: true,
  });
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  const failures = [];
  page.on("pageerror", (error) => failures.push(error.message));
  await page.goto(residentUrl);
  await page.locator("input").nth(0).fill(username);
  await page.locator("input").nth(1).fill(password);
  await button(page, "登录").click();
  await page.locator(".balance").filter({ hasText: "100" }).waitFor();
  async function catalog() {
    await page
      .locator(".bottom-nav uni-button")
      .filter({ hasText: "兑换" })
      .click();
    await page.getByText(name, { exact: true }).click();
    await button(page, "确认兑换").waitFor();
  }
  return {
    page,
    token,
    reward,
    name,
    failures,
    context,
    catalog,
    shelf: (onShelf) =>
      call(
        `/admin/communities/${community}/rewards/${reward.id}/shelf`,
        owner,
        "POST",
        { onShelf },
      ),
    orders: () => call("/me/orders", token),
    ledger: () => call("/me/ledger", token),
  };
}

test("committed redemption remains an order when the following GET refresh fails", async () => {
  const f = await fixture();
  try {
    await f.catalog();
    let committed = false;
    let refreshAborted = false;
    let resolveCommitted;
    const committedOrder = new Promise((resolve) => {
      resolveCommitted = resolve;
    });
    await f.page.route("**/api/**", async (route) => {
      const request = route.request();
      if (
        request.method() === "POST" &&
        new URL(request.url()).pathname === "/api/orders"
      ) {
        const response = await route.fetch();
        assert.equal(response.status(), 201);
        committed = true;
        resolveCommitted(await response.json());
        return route.fulfill({ response });
      }
      if (
        committed &&
        request.method() === "GET" &&
        new URL(request.url()).pathname === "/api/me"
      ) {
        refreshAborted = true;
        return route.abort("failed");
      }
      return route.continue();
    });
    await button(f.page, "确认兑换").click();
    const order = await committedOrder;
    assert.ok(order);
    // Regression: the original page left a fresh "确认兑换" button here.
    await f.page.getByText("订单编号 #" + order.id, { exact: true }).waitFor();
    await f.page.locator(".notice").waitFor({ state: "hidden" });
    assert.equal(refreshAborted, true);
    assert.equal(await button(f.page, "确认兑换").count(), 0);
    assert.equal((await f.orders()).length, 1);
    assert.equal(
      (await f.ledger()).entries.filter((e) => e.sourceType === "REDEMPTION")
        .length,
      1,
    );
    assert.deepEqual(f.failures, []);
  } finally {
    await f.page.unrouteAll({ behavior: "wait" });
    await f.context.close();
  }
});

test("lost POST response reconciles through owned orders after reward goes off shelf and reloads", async () => {
  const f = await fixture();
  try {
    await f.catalog();
    let lostRequestId;
    let committedOrder;
    await f.page.route("**/api/orders", async (route) => {
      lostRequestId = route.request().postDataJSON().requestId;
      const response = await route.fetch();
      assert.equal(response.status(), 201);
      committedOrder = await response.json();
      await route.abort("failed");
    });
    await button(f.page, "确认兑换").click();
    await f.page.getByRole("alert").waitFor();
    assert.ok(lostRequestId);
    assert.ok(committedOrder.id);
    await f.shelf(false);
    await f.page.unroute("**/api/orders");
    await f.page.reload();
    await f.page.locator(".balance").filter({ hasText: "90" }).waitFor();
    await f.page
      .locator(".bottom-nav uni-button")
      .filter({ hasText: "兑换" })
      .click();
    assert.equal(await f.page.getByText(f.name, { exact: true }).count(), 0);
    await button(f.page, "我的订单 →").click();
    await f.page.getByText(f.name, { exact: true }).click();
    await f.page
      .getByText("订单编号 #" + committedOrder.id, { exact: true })
      .waitFor();
    await f.shelf(true);
    await f.page.reload();
    await f.page.locator(".balance").filter({ hasText: "90" }).waitFor();
    await f.catalog();
    // Reconciled success must allow a genuinely new intentional purchase.
    assert.equal(await button(f.page, "继续确认原兑换").count(), 0);
    let nextRequestId;
    await f.page.route("**/api/orders", async (route) => {
      nextRequestId = route.request().postDataJSON().requestId;
      await route.continue();
    });
    await button(f.page, "确认兑换").click();
    await f.page
      .getByText("兑换结果已确认，请查看订单状态和领取说明", { exact: true })
      .waitFor();
    assert.notEqual(nextRequestId, lostRequestId);
    assert.equal((await f.orders()).length, 2);
    assert.equal(
      (await f.ledger()).entries.filter((e) => e.sourceType === "REDEMPTION")
        .length,
      2,
    );
    assert.deepEqual(f.failures, []);
  } finally {
    await f.page.unrouteAll({ behavior: "wait" });
    await f.context.close();
  }
});

test("unresolved intent remains recoverable in orders without an on-shelf catalog entry", async () => {
  const f = await fixture();
  try {
    await f.catalog();
    let originalRequestId;
    await f.page.route("**/api/orders", async (route) => {
      originalRequestId = route.request().postDataJSON().requestId;
      await route.abort("failed"); // Ambiguous transport error; server did not commit this one.
    });
    await button(f.page, "确认兑换").click();
    await f.page.getByRole("alert").waitFor();
    await f.shelf(false);
    await f.page.unroute("**/api/orders");
    await f.page.reload();
    await f.page.locator(".balance").filter({ hasText: "100" }).waitFor();
    await f.page
      .locator(".bottom-nav uni-button")
      .filter({ hasText: "兑换" })
      .click();
    assert.equal(await f.page.getByText(f.name, { exact: true }).count(), 0);
    await button(f.page, "我的订单 →").click();
    await button(f.page, "继续确认原兑换").waitFor();
    // A rejected off-shelf retry still does not establish whether an earlier request committed.
    await button(f.page, "继续确认原兑换").click();
    await f.page.getByRole("alert").waitFor();
    await button(f.page, "继续确认原兑换").waitFor();
    assert.equal((await f.orders()).length, 0);
    await f.shelf(true);
    await f.page.reload();
    await f.page.locator(".balance").filter({ hasText: "100" }).waitFor();
    await f.page
      .locator(".bottom-nav uni-button")
      .filter({ hasText: "兑换" })
      .click();
    await button(f.page, "我的订单 →").click();
    let retriedRequestId;
    await f.page.route("**/api/orders", async (route) => {
      retriedRequestId = route.request().postDataJSON().requestId;
      await route.continue();
    });
    await button(f.page, "继续确认原兑换").click();
    await f.page
      .getByText("兑换结果已确认，请查看订单状态和领取说明", { exact: true })
      .waitFor();
    assert.equal(retriedRequestId, originalRequestId);
    assert.equal((await f.orders()).length, 1);
    assert.deepEqual(f.failures, []);
  } finally {
    await f.page.unrouteAll({ behavior: "wait" });
    await f.context.close();
  }
});
