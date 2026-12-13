import { defineConfig } from "vite";
import uni from "@dcloudio/vite-plugin-uni";

// 6.2 终极重画：src/v62/ 里的页面照 Gemini 原型的类名写（Tailwind 的写法，带 [ ] / . # % : 这些字符），
// 小程序的类名不认这些字符，编译时统一换成下划线。样式文件 src/styles/tw62.css 是用同一条换法生成的
// （界面稿/6.2-终极重画/工具/make_tw.py 的 safe()），两边要一起改。
const safe62 = (s: string) => s.replace(/[\[\]/.#%:()!,+*'"]/g, "_");
const tw62Classes = () => ({
  name: "tw62-classes",
  enforce: "pre" as const,
  transform(code: string, id: string) {
    if (!/\/src\/v62\/.*\.vue$/.test(id.split("?")[0]) || id.includes("?")) return null;
    const i = code.indexOf("<template>"), j = code.lastIndexOf("</template>");
    if (i < 0 || j < 0) return null;
    let tpl = code.slice(i, j);
    // 写死的 class="..."：每个词换一遍
    tpl = tpl.replace(/(\s)class="([^"]*)"/g, (_m, sp, v) => `${sp}class="${v.split(/\s+/).map(safe62).join(" ")}"`);
    // 动态的 :class="..."：只换单引号里的词
    tpl = tpl.replace(/(\s):class="([^"]*)"/g, (_m, sp, v) => `${sp}:class="${v.replace(/'([^']*)'/g, (_q: string, w: string) => "'" + w.split(/\s+/).map(safe62).join(" ") + "'")}"`);
    return { code: code.slice(0, i) + tpl + code.slice(j), map: null };
  },
});

// https://vitejs.dev/config/
// 0.6.0-Prep 主包瘦身：演示酒图（static/demo，0.63 MB）和假收款码只有老页面在用，老页面不进小程序的包了，
// 这两样也从小程序的包里拿掉（网页版、App 照旧带着）。uni 会把 src/static 整个拷进包，所以在打完包以后删
import { rmSync, existsSync, readFileSync } from "node:fs";
import { Agent as HttpsAgent } from "node:https";
import { join, resolve } from "node:path";
const tiyanAgent = new HttpsAgent({ keepAlive: true, maxSockets: 8, keepAliveMsecs: 30000 });
const slimMp = () => ({
  name: "slim-mp-static",
  closeBundle() {
    if (process.env.UNI_PLATFORM !== "mp-weixin") return;
    const out = process.env.UNI_OUTPUT_DIR || "";
    if (!out || !/mp-weixin/.test(out)) return;
    for (const p of ["static/demo", "static/fake-qr.svg"]) {
      const f = join(out, p);
      if (existsSync(f)) rmSync(f, { recursive: true, force: true });
    }
  },
});

// 真·小程序发布版实时网页评审台：仅在本机 H5 dev 模式挂载 /studio.html，不进小程序包（0 字节影响）
const liveStudioServe = () => ({
  name: "live-studio-serve",
  configureServer(server: any) {
    const htmlPath = resolve(__dirname, "../../界面稿/真机网页评审台/studio-live.html");
    server.middlewares.use((req: any, res: any, next: any) => {
      const url = (req.url || "").split("?")[0];
      if (url === "/favicon.ico") {
        res.statusCode = 204;
        res.end();
        return;
      }
      if (url === "/studio.html" || url === "/studio") {
        if (existsSync(htmlPath)) {
          res.statusCode = 200;
          res.setHeader("Content-Type", "text/html; charset=utf-8");
          res.setHeader("Cache-Control", "no-store");
          res.end(readFileSync(htmlPath, "utf-8"));
          return;
        }
      }
      next();
    });
  },
});

export default defineConfig({
  plugins: [tw62Classes(), uni(), slimMp(), liveStudioServe()],
  server: {
    // 网页实时评审台直连体验服真数据（与微信体验版小程序共用同一套实时库，零跨域问题；仅本机 H5 开发态生效，不进小程序包）
    proxy: {
      "/tiyan-api": {
        target: "https://pos.1kb2027.com",
        changeOrigin: true,
        secure: true,
        agent: tiyanAgent,
        timeout: 30000,
        proxyTimeout: 30000,
        rewrite: (p) => p.replace(/^\/tiyan-api/, "/admin-api"),
      },
    },
  },
  build: {
    // 编译出来的代码不留 ES2020 的写法（??、?.）。2026-12-08 第一次往微信上传时被开发者工具拦下：
    // 它上传前会把每个 js 检查一遍，不认 ??（报 invalid file ... Unexpected token ?）。
    // 我们又不能让开发者工具自己"ES6 转 ES5"（manifest.json 里 es6 关着，原因写在那里），所以在这里编译时就转掉。
    // 跟 vite 默认的那一组一样，只把 es2020 换成了 es2019：别的写法照旧，改动最小。
    // scripts/build-mp-tiyan.sh 会查包里还有没有 ??、?.
    target: ["es2019", "edge88", "firefox78", "chrome87", "safari14"],
  },
});
