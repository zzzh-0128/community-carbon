import { defineConfig, loadEnv } from "vite";
import uniModule from "@dcloudio/vite-plugin-uni";

const uni = (uniModule as any).default || uniModule;

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, ".", "CARBON_");

  return {
    plugins: [uni()],
    server: {
      host: "0.0.0.0",
      port: 5174,
      strictPort: true,
      proxy: {
        "/api": {
          target: env.CARBON_API_ORIGIN || "http://127.0.0.1:8080",
          changeOrigin: true,
        },
      },
    },
  };
});
