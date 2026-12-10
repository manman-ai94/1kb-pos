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
export default defineConfig({
  plugins: [tw62Classes(), uni()],
  build: {
    // 编译出来的代码不留 ES2020 的写法（??、?.）。2026-12-08 第一次往微信上传时被开发者工具拦下：
    // 它上传前会把每个 js 检查一遍，不认 ??（报 invalid file ... Unexpected token ?）。
    // 我们又不能让开发者工具自己"ES6 转 ES5"（manifest.json 里 es6 关着，原因写在那里），所以在这里编译时就转掉。
    // 跟 vite 默认的那一组一样，只把 es2020 换成了 es2019：别的写法照旧，改动最小。
    // scripts/build-mp-tiyan.sh 会查包里还有没有 ??、?.
    target: ["es2019", "edge88", "firefox78", "chrome87", "safari14"],
  },
});
