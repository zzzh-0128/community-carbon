import type { Membership } from "./types";
type Options = Record<string, any> & {
  success: (value: any) => void;
  fail: (value: any) => void;
};
export interface UniAdapter {
  getStorageSync(key: string): any;
  setStorageSync(key: string, value: any): void;
  removeStorageSync(key: string): void;
  request(options: Options): any;
  uploadFile(options: Options): any;
  chooseImage(options: Options): any;
}
export function membershipMessage(m: Membership): string {
  if (m.communityId) return "";
  return m.pending
    ? "加入申请已提交，等待社区管理员审批。"
    : "先加入社区，开启低碳活动与积分兑换。";
}
export function beijingDate(now = new Date()): string {
  return new Date(now.getTime() + 8 * 3600000).toISOString().slice(0, 10);
}
export function createResidentClient(adapter: UniAdapter, base = "/api") {
  const sessionKey = "carbon.resident.token",
    intentKey = "carbon.resident.redemptions";
  const ended = new Set<() => void>();
  let generation = 0;
  const token = () => String(adapter.getStorageSync(sessionKey) || "");
  const clear = () => {
    generation++;
    adapter.removeStorageSync(sessionKey);
    adapter.removeStorageSync(intentKey);
    ended.forEach((fn) => fn());
  };
  const headers = () =>
    token()
      ? {
          Authorization: `Bearer ${token()}`,
        }
      : {};
  function result<T>(response: any): T {
    if (response.statusCode === 401) {
      clear();
      throw new Error("登录已过期，请重新登录");
    }
    if (response.statusCode < 200 || response.statusCode >= 300) {
      const body =
        typeof response.data === "string"
          ? parse(response.data)
          : response.data;
      throw new Error(
        body?.message ||
          body?.detail ||
          (
            {
              403: "暂无权限，请检查社区归属",
              404: "记录不存在或已不可访问",
              409: "状态已变化，请刷新后重试",
              400: "请检查填写内容",
            } as Record<number, string>
          )[response.statusCode] ||
          "服务暂时不可用，请稍后重试",
      );
    }
    return response.data as T;
  }
  function parse(value: string) {
    try {
      return JSON.parse(value);
    } catch {
      return {};
    }
  }
  function request<T = any>(
    path: string,
    method = "GET",
    data?: any,
  ): Promise<T> {
    const version = generation;
    return new Promise((resolve, reject) =>
      adapter.request({
        url: base + path,
        method,
        data,
        header: {
          ...headers(),
          "Content-Type": "application/json",
        },
        timeout: 20000,
        success: (r) => {
          try {
            if (version !== generation) throw new Error("会话已结束");
            resolve(result<T>(r));
          } catch (e) {
            reject(e);
          }
        },
        fail: () => reject(new Error("连接中断，请检查网络后重试")),
      }),
    );
  }
  return {
    token,
    get: <T = any>(path: string) => request<T>(path),
    request,
    onSessionEnd: (callback: () => void) => {
      ended.add(callback);
      return () => ended.delete(callback);
    },
    async login(username: string, password: string) {
      const r = await request<{
        token: string;
      }>("/sessions", "POST", {
        username,
        password,
      });
      adapter.setStorageSync(sessionKey, r.token);
    },
    register: (username: string, password: string) =>
      request("/accounts", "POST", {
        username,
        password,
      }),
    async logout() {
      try {
        await request("/sessions/current", "DELETE");
      } finally {
        clear();
      }
    },
    choosePhoto(): Promise<string> {
      return new Promise((resolve, reject) =>
        adapter.chooseImage({
          count: 1,
          sizeType: ["compressed"],
          sourceType: ["album", "camera"],
          success: (r) => resolve(r.tempFilePaths[0]),
          fail: () =>
            reject(
              new Error("未选择照片；如照片权限被拒，请允许权限后重新选图"),
            ),
        }),
      );
    },
    claim(
      activity: number,
      quantity: string,
      behaviorDate: string,
      filePath: string,
    ): Promise<any> {
      if (!/^\d+(\.\d+)?$/.test(quantity) || Number(quantity) <= 0)
        return Promise.reject(new Error("请输入大于零的实际数量"));
      if (!filePath) return Promise.reject(new Error("请先选择凭证照片"));
      const version = generation;
      return new Promise((resolve, reject) =>
        adapter.uploadFile({
          url: `${base}/me/activities/${activity}/claims`,
          filePath,
          name: "file",
          header: headers(),
          formData: {
            quantity,
            behaviorDate,
          },
          timeout: 30000,
          success: (r) => {
            try {
              if (version !== generation) throw new Error("会话已结束");
              resolve(
                result({
                  ...r,
                  data: parse(r.data),
                }),
              );
            } catch (e) {
              reject(e);
            }
          },
          fail: () => reject(new Error("连接中断，请检查申报记录后重试")),
        }),
      );
    },
    pendingRedemption(id: number): string | undefined {
      return (adapter.getStorageSync(intentKey) || {})[id];
    },
    pendingRedemptions(): { rewardId: number; requestId: string }[] {
      const intents: Record<string, string> =
        adapter.getStorageSync(intentKey) || {};
      return Object.entries(intents).map(([id, requestId]) => ({
        rewardId: Number(id),
        requestId,
      }));
    },
    reconcileRedemptions(orders: { rewardId: number; requestId: string }[]) {
      const intents = { ...(adapter.getStorageSync(intentKey) || {}) };
      for (const order of orders) {
        if (intents[order.rewardId] === order.requestId)
          delete intents[order.rewardId];
      }
      adapter.setStorageSync(intentKey, intents);
    },
    async redeem(rewardId: number) {
      const version = generation;
      const intents = {
        ...(adapter.getStorageSync(intentKey) || {}),
      };
      if (!intents[rewardId])
        intents[rewardId] =
          `resident-${Date.now()}-${Math.random().toString(36).slice(2)}`;
      adapter.setStorageSync(intentKey, intents);
      const order = await request("/orders", "POST", {
        rewardId,
        requestId: intents[rewardId],
      });
      if (version === generation) {
        const current = {
          ...(adapter.getStorageSync(intentKey) || {}),
        };
        delete current[rewardId];
        adapter.setStorageSync(intentKey, current);
      }
      return order;
    },
    privateImage(path: string): Promise<string> {
      const version = generation;
      return new Promise((resolve, reject) =>
        adapter.request({
          url: base + path,
          header: headers(),
          responseType: "arraybuffer",
          timeout: 20000,
          success: (r) => {
            try {
              if (version !== generation) throw new Error("会话已结束");
              result(r);
              const bytes = new Uint8Array(r.data);
              let binary = "";
              bytes.forEach((b) => {
                binary += String.fromCharCode(b);
              });
              const encode =
                typeof btoa === "function"
                  ? btoa(binary)
                  : uni.arrayBufferToBase64(r.data);
              const contentType =
                r.header?.["Content-Type"] ||
                r.header?.["content-type"] ||
                "image/jpeg";
              resolve(`data:${contentType};base64,${encode}`);
            } catch (e) {
              reject(e);
            }
          },
          fail: () => reject(new Error("图片加载失败，请重试")),
        }),
      );
    },
  };
}
