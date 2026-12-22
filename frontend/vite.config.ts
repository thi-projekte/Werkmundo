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
});
