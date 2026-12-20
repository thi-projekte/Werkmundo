import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      "/svc/offer": {
        target: "http://127.0.0.1:8082",
        rewrite: (path) => path.replace(/^\/svc\/offer(?=\/|$)/, ""),
      },
      "/svc/invoice": {
        target: "http://127.0.0.1:8084",
        rewrite: (path) => path.replace(/^\/svc\/invoice(?=\/|$)/, ""),
      },
    },
  },
  // Keep the production bundle compatible with Safari 15.4+ (including iOS).
  build: { target: ["es2020", "chrome87", "edge88", "firefox78", "safari15.4"], cssTarget: "safari15.4" },
});
