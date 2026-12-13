import { describe, it, expect } from "vitest";
import {
  createResidentClient,
  membershipMessage,
  type UniAdapter,
} from "../src/api/client";
function harness() {
  const storage = new Map<string, unknown>();
  const sent: any[] = [];
  let failOrder = false;
  let denied = true;
  const adapter: UniAdapter = {
    getStorageSync: (key) => storage.get(key),
    setStorageSync: (key, value) => {
      storage.set(key, value);
    },
    removeStorageSync: (key) => {
      storage.delete(key);
    },
    request: (options) => {
      sent.push(options);
      if (options.url.endsWith("/orders") && failOrder)
        options.fail({
          errMsg: "request:fail timeout",
        });
      else
        options.success({
          statusCode: 200,
          data: options.url.endsWith("/sessions")
            ? {
                token: "token-one",
              }
            : {
                id: 8,
              },
        });
    },
    uploadFile: (options) => {
      sent.push(options);
      options.success({
        statusCode: 201,
        data: '{"id":9}',
      });
    },
    chooseImage: (options) =>
      denied
        ? options.fail({
            errMsg: "chooseImage:fail auth deny",
          })
        : options.success({
            tempFilePaths: ["photo.jpg"],
          }),
  };
  return {
    adapter,
    sent,
    storage,
    setFailOrder: (v: boolean) => {
      failOrder = v;
    },
    allowPhotos: () => {
      denied = false;
    },
  };
}
describe("居民真实 uni 适配层流程", () => {
  it("未加入或等待审批时给出明确入口，不把空余额当作社区成员", () => {
    expect(
      membershipMessage({
        communityId: null,
        pending: null,
      }),
    ).toContain("加入社区");
    expect(
      membershipMessage({
        communityId: null,
        pending: {
          id: 1,
        },
      }),
    ).toContain("等待");
    expect(
      membershipMessage({
        communityId: 2,
        balance: 0,
        pending: null,
      }),
    ).toBe("");
  });
  it("照片权限被拒后可再次调用真实选择适配器，并提交数量、北京日期和照片", async () => {
    const h = harness();
    const client = createResidentClient(h.adapter);
    await expect(client.choosePhoto()).rejects.toThrow("权限");
    h.allowPhotos();
    const photo = await client.choosePhoto();
    await client.claim(3, "1.50", "2026-12-09", photo);
    expect(h.sent[0]).toMatchObject({
      url: "/api/me/activities/3/claims",
      filePath: "photo.jpg",
      name: "file",
      formData: {
        quantity: "1.50",
        behaviorDate: "2026-12-09",
      },
    });
  });
  it("兑换超时与重启后同一兑换意图继续使用原请求编号，成功后才清除", async () => {
    const h = harness();
    let client = createResidentClient(h.adapter);
    await client.login("resident", "secret");
    h.setFailOrder(true);
    await expect(client.redeem(4)).rejects.toThrow("连接");
    const first = h.sent[h.sent.length - 1].data.requestId;
    client = createResidentClient(h.adapter);
    await expect(client.redeem(4)).rejects.toThrow();
    expect(h.sent[h.sent.length - 1].data.requestId).toBe(first);
    h.setFailOrder(false);
    await client.redeem(4);
    expect(h.sent[h.sent.length - 1].data.requestId).toBe(first);
    expect(client.pendingRedemption(4)).toBeUndefined();
  });
  it("退出即使服务端不可达也清除令牌、持久兑换意图及页面缓存", async () => {
    const h = harness();
    const client = createResidentClient(h.adapter);
    await client.login("resident", "secret");
    h.setFailOrder(true);
    await expect(client.redeem(4)).rejects.toThrow();
    let cleared = false;
    client.onSessionEnd(() => {
      cleared = true;
    });
    h.adapter.request = (options) => options.fail({ errMsg: "offline" });
    await expect(client.logout()).rejects.toThrow("连接");
    expect(client.token()).toBe("");
    expect(client.pendingRedemption(4)).toBeUndefined();
    expect(cleared).toBe(true);
    expect([...h.storage.keys()]).toEqual([]);
  });
  it("401 清理登录态且请求只通过 Authorization Bearer 头传递令牌", async () => {
    const h = harness();
    const client = createResidentClient(h.adapter);
    await client.login("resident", "secret");
    h.adapter.request = (o) => {
      h.sent.push(o);
      o.success({
        statusCode: 401,
        data: {},
      });
    };
    await expect(client.get("/me")).rejects.toThrow("登录");
    expect(h.sent[h.sent.length - 1].header.Authorization).toBe(
      "Bearer token-one",
    );
    expect(h.sent[h.sent.length - 1].url).not.toContain("token-one");
    expect(client.token()).toBe("");
  });
});

