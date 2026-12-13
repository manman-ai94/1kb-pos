# -*- coding: utf-8 -*-
"""
Build 1kb_v63_studio.html by evolving 6.2 full interactive studio (all 10 views + 29 overlays)
with our finalized-so-far 6.3 Boss Dashboard + 0.5.5 real-app parity upgrades (ReservationsView,
MoreView Account/Ledger entries, EmptyTableSheet reservation lock mode, GuestLocker multi-bottle).
"""
import os, re, base64

BASE_62 = "/Users/man/酒吧收银系统/界面稿/6.2-终极重画/1kb_pos_redesign_studio.html"
BOSS_63 = "/Users/man/酒吧收银系统/界面稿/6.3-老板首页方案/boss_dashboard_v63.html"
TW_LOCAL = "/Users/man/酒吧收银系统/界面稿/6.2-终极重画/工具/收到的/tailwind-generated.css"
LOGO_SVG_PATH = "/Users/man/酒吧收银系统/代码/app/src/static/brand/logo.svg"
OUT_DIR = "/Users/man/酒吧收银系统/界面稿/6.3-全端升级方案"
OUT_HTML = os.path.join(OUT_DIR, "1kb_v63_studio.html")
POSTER_BG_PATH = os.path.join(OUT_DIR, "bar_invite_cover.jpg")

os.makedirs(OUT_DIR, exist_ok=True)
POSTER_BG_URI = ""
if os.path.exists(POSTER_BG_PATH):
    POSTER_BG_URI = "data:image/jpeg;base64," + base64.b64encode(open(POSTER_BG_PATH, "rb").read()).decode("ascii")

src62 = open(BASE_62, encoding="utf-8").read()
src63 = open(BOSS_63, encoding="utf-8").read()
tw_css = open(TW_LOCAL, encoding="utf-8").read()
def _svg_uri(svg_str: str) -> str:
    return "data:image/svg+xml;base64," + base64.b64encode(svg_str.strip().encode("utf-8")).decode("ascii")

# 3 bespoke TRUE 3D Sculpted Vector 1Kb Logos (extruded thickness + dual-facet bevels + ruby reflection + ground shadow)
LOGO_A_SVG = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 264 128" width="264" height="128">
  <defs>
    <!-- Soft darkroom studio floor shadow -->
    <radialGradient id="floorShA" cx="50%" cy="50%" r="50%">
      <stop offset="0%" stop-color="#000000" stop-opacity="0.92"/>
      <stop offset="65%" stop-color="#000000" stop-opacity="0.45"/>
      <stop offset="100%" stop-color="#000000" stop-opacity="0"/>
    </radialGradient>
    <!-- 3D Extruded Gunmetal Side Wall -->
    <linearGradient id="sideA" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0%" stop-color="#52586A"/>
      <stop offset="48%" stop-color="#272A36"/>
      <stop offset="100%" stop-color="#13151C"/>
    </linearGradient>
    <!-- Top Specular Chamfer Bevel -->
    <linearGradient id="bevelA" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0%" stop-color="#FFFFFF"/>
      <stop offset="50%" stop-color="#CFD6E6"/>
      <stop offset="100%" stop-color="#6F778C"/>
    </linearGradient>
    <!-- Liquid Brushed Titanium Front Face -->
    <linearGradient id="faceA" x1="0" y1="10" x2="0" y2="108" gradientUnits="userSpaceOnUse">
      <stop offset="0%" stop-color="#FFFFFF"/>
      <stop offset="28%" stop-color="#E7EBF4"/>
      <stop offset="52%" stop-color="#B9C1D4"/>
      <stop offset="76%" stop-color="#8B93A8"/>
      <stop offset="100%" stop-color="#DCE1EC"/>
    </linearGradient>
    <!-- Crimson inner wall bounce light inside b bowl -->
    <radialGradient id="bounceA" cx="50%" cy="50%" r="50%">
      <stop offset="0%" stop-color="#FF3D5E" stop-opacity="0.72"/>
      <stop offset="45%" stop-color="#C4253D" stop-opacity="0.26"/>
      <stop offset="100%" stop-color="#C4253D" stop-opacity="0"/>
    </radialGradient>
    <!-- 3D Faceted Blood-Ruby Gem -->
    <radialGradient id="rubyA" cx="35%" cy="28%" r="70%">
      <stop offset="0%" stop-color="#FF8AA0"/>
      <stop offset="32%" stop-color="#E62B4A"/>
      <stop offset="74%" stop-color="#9A1128"/>
      <stop offset="100%" stop-color="#4A0612"/>
    </radialGradient>
    <linearGradient id="rubyRimA" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0%" stop-color="#FFB8C6" stop-opacity="0.85"/>
      <stop offset="50%" stop-color="#C4253D" stop-opacity="0.25"/>
      <stop offset="100%" stop-color="#FF5C7A" stop-opacity="0.65"/>
    </linearGradient>
  </defs>
  <!-- Ambient studio floor cast shadow -->
  <ellipse cx="134" cy="113" rx="108" ry="8.5" fill="url(#floorShA)"/>
  <!-- Layer 1: Deep 3D Extrusion Depth (shifted +5, +6) -->
  <g transform="translate(5,6)" fill="url(#sideA)">
    <path d="M40 16 H57 V102 H40 V35 L23 46 L16 35 L40 16 Z"/>
    <path d="M80 16 H97 V102 H80 Z"/>
    <path d="M138 16 H158 L115 57 L101 49 Z"/>
    <path d="M117 58 L161 102 H140 L104 64 Z"/>
    <path d="M174 16 H190 V102 H174 Z"/>
    <path d="M190 43 C197 38 206 36 216 37 C236 39 249 54 249 70 C249 88 235 103 214 103 C203 103 195 100 190 95 V81 C195 87 203 90 213 90 C225 90 234 81 234 69.5 C234 58 225 49 213 49 C203 49 195 53 190 59 Z"/>
  </g>
  <!-- Layer 2: Mid 3D Metallic Shoulder (shifted +2.5, +3) -->
  <g transform="translate(2.5,3)" fill="#383D4C" opacity="0.92">
    <path d="M40 16 H57 V102 H40 V35 L23 46 L16 35 L40 16 Z"/>
    <path d="M80 16 H97 V102 H80 Z"/>
    <path d="M138 16 H158 L115 57 L101 49 Z"/>
    <path d="M117 58 L161 102 H140 L104 64 Z"/>
    <path d="M174 16 H190 V102 H174 Z"/>
    <path d="M190 43 C197 38 206 36 216 37 C236 39 249 54 249 70 C249 88 235 103 214 103 C203 103 195 100 190 95 V81 C195 87 203 90 213 90 C225 90 234 81 234 69.5 C234 58 225 49 213 49 C203 49 195 53 190 59 Z"/>
  </g>
  <!-- Layer 3: Precision Brushed Titanium Front Face + 1px Specular Bevel Stroke -->
  <g fill="url(#faceA)" stroke="url(#bevelA)" stroke-width="0.9" stroke-linejoin="miter">
    <path d="M40 16 H57 V102 H40 V35 L23 46 L16 35 L40 16 Z"/>
    <path d="M80 16 H97 V102 H80 Z"/>
    <path d="M138 16 H158 L115 57 L101 49 Z"/>
    <path d="M117 58 L161 102 H140 L104 64 Z"/>
    <path d="M174 16 H190 V102 H174 Z"/>
    <path d="M190 43 C197 38 206 36 216 37 C236 39 249 54 249 70 C249 88 235 103 214 103 C203 103 195 100 190 95 V81 C195 87 203 90 213 90 C225 90 234 81 234 69.5 C234 58 225 49 213 49 C203 49 195 53 190 59 Z"/>
  </g>
  <!-- Layer 4: Subtle Inner Specular Ridge Highlights on Front Face -->
  <g fill="#FFFFFF" opacity="0.34">
    <path d="M41.5 17.5 H55.5 V20.5 H41.5 Z"/>
    <path d="M81.5 17.5 H95.5 V20.5 H81.5 Z"/>
    <path d="M175.5 17.5 H188.5 V20.5 H175.5 Z"/>
  </g>
  <!-- Layer 5: 3D Blood-Ruby Gem Core + Inner Chamber Glow Reflection -->
  <circle cx="212" cy="69.5" r="24" fill="url(#bounceA)"/>
  <ellipse cx="214.5" cy="73.5" rx="10.5" ry="9.5" fill="#1C0308" opacity="0.65"/>
  <circle cx="212" cy="69.5" r="11.2" fill="url(#rubyA)" stroke="url(#rubyRimA)" stroke-width="0.9"/>
  <!-- Geometric diamond facet glint on ruby -->
  <path d="M212 60.5 L217.5 67.5 L212 72.5 L206.5 67.5 Z" fill="#FFFFFF" opacity="0.22"/>
  <circle cx="208.2" cy="65.2" r="2.4" fill="#FFF2F5" opacity="0.92"/>
  <circle cx="215.8" cy="73.6" r="1.2" fill="#FF9EB2" opacity="0.58"/>
</svg>"""

LOGO_B_SVG = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 264 128" width="264" height="128">
  <defs>
    <radialGradient id="floorShB" cx="50%" cy="50%" r="50%">
      <stop offset="0%" stop-color="#000000" stop-opacity="0.92"/>
      <stop offset="100%" stop-color="#000000" stop-opacity="0"/>
    </radialGradient>
    <!-- Dual-Facet 3D Chiseled Prism Light & Shadow Faces (Porsche / Patek sculptural style) -->
    <linearGradient id="litB" x1="0" y1="12" x2="0" y2="104" gradientUnits="userSpaceOnUse">
      <stop offset="0%" stop-color="#FFFFFF"/>
      <stop offset="45%" stop-color="#E3E8F3"/>
      <stop offset="100%" stop-color="#AEB6CA"/>
    </linearGradient>
    <linearGradient id="darkB" x1="0" y1="12" x2="0" y2="104" gradientUnits="userSpaceOnUse">
      <stop offset="0%" stop-color="#9CA4B8"/>
      <stop offset="50%" stop-color="#585F73"/>
      <stop offset="100%" stop-color="#2E3240"/>
    </linearGradient>
    <radialGradient id="rubyB" cx="34%" cy="28%" r="72%">
      <stop offset="0%" stop-color="#FF8DA5"/>
      <stop offset="38%" stop-color="#DC2242"/>
      <stop offset="85%" stop-color="#7B0B1E"/>
      <stop offset="100%" stop-color="#3E050F"/>
    </radialGradient>
    <radialGradient id="glowB" cx="50%" cy="50%" r="50%">
      <stop offset="0%" stop-color="#FF3B5C" stop-opacity="0.68"/>
      <stop offset="100%" stop-color="#C4253D" stop-opacity="0"/>
    </radialGradient>
  </defs>
  <ellipse cx="134" cy="113" rx="108" ry="8.5" fill="url(#floorShB)"/>
  <!-- Chiseled 3D Prism '1': Left bright facet + Right shadow facet -->
  <polygon points="48,14 48,102 38,102 38,34 21,45 15,35 38,14" fill="url(#litB)"/>
  <polygon points="48,14 58,20 58,102 48,102" fill="url(#darkB)"/>
  <polygon points="38,14 48,14 58,20 48,20" fill="#FFFFFF" opacity="0.85"/>
  <!-- Chiseled 3D Prism 'K': Faceted stem + faceted split wings -->
  <polygon points="88,14 88,102 78,102 78,14" fill="url(#litB)"/>
  <polygon points="88,14 98,19 98,102 88,102" fill="url(#darkB)"/>
  <polygon points="140,14 156,14 114,56 104,49" fill="url(#litB)"/>
  <polygon points="156,14 162,21 120,60 114,56" fill="url(#darkB)"/>
  <polygon points="116,56 160,102 146,102 106,62" fill="url(#litB)"/>
  <polygon points="116,56 125,56 166,99 160,102" fill="url(#darkB)"/>
  <!-- Chiseled 3D Prism 'b' -->
  <polygon points="181,14 181,102 172,102 172,14" fill="url(#litB)"/>
  <polygon points="181,14 190,19 190,102 181,102" fill="url(#darkB)"/>
  <path d="M190 46 C198 40 208 38 218 39 C237 41 249 55 249 71 C249 88 235 103 215 103 C204 103 195 99 190 94 V82 C195 88 203 91 213 91 C224 91 233 82 233 71 C233 60 224 51 213 51 C203 51 195 55 190 61 Z" fill="url(#darkB)"/>
  <path d="M188 42 C196 36 206 34 216 35 C235 37 247 51 247 67 C247 84 233 99 213 99 C202 99 193 95 188 90 V78 C193 84 201 87 211 87 C222 87 231 78 231 67 C231 56 222 47 211 47 C201 47 193 51 188 57 Z" fill="url(#litB)"/>
  <!-- Faceted 3D Ruby Octahedron Gem inside b -->
  <circle cx="211" cy="67" r="23" fill="url(#glowB)"/>
  <polygon points="211,54 222.5,67 211,80 199.5,67" fill="url(#rubyB)" stroke="#FFB3C2" stroke-opacity="0.65" stroke-width="0.8"/>
  <polygon points="211,54 217,67 211,72 205,67" fill="#FFFFFF" opacity="0.28"/>
  <circle cx="208.5" cy="63" r="1.9" fill="#FFF4F6" opacity="0.92"/>
</svg>"""

LOGO_C_SVG = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 264 128" width="264" height="128">
  <defs>
    <radialGradient id="floorShC" cx="50%" cy="50%" r="50%">
      <stop offset="0%" stop-color="#000000" stop-opacity="0.92"/>
      <stop offset="100%" stop-color="#000000" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="sideC" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0%" stop-color="#4A5062"/>
      <stop offset="100%" stop-color="#14161E"/>
    </linearGradient>
    <linearGradient id="faceC" x1="0" y1="12" x2="0" y2="104" gradientUnits="userSpaceOnUse">
      <stop offset="0%" stop-color="#FFFFFF"/>
      <stop offset="45%" stop-color="#E5E9F4"/>
      <stop offset="82%" stop-color="#9BA3B8"/>
      <stop offset="100%" stop-color="#DCE1EC"/>
    </linearGradient>
    <radialGradient id="rubyC" cx="38%" cy="30%" r="68%">
      <stop offset="0%" stop-color="#FF8AA2"/>
      <stop offset="45%" stop-color="#D92341"/>
      <stop offset="100%" stop-color="#600817"/>
    </radialGradient>
    <radialGradient id="glowC" cx="50%" cy="50%" r="50%">
      <stop offset="0%" stop-color="#FF3B5C" stop-opacity="0.64"/>
      <stop offset="100%" stop-color="#C4253D" stop-opacity="0"/>
    </radialGradient>
  </defs>
  <ellipse cx="134" cy="113" rx="108" ry="8.5" fill="url(#floorShC)"/>
  <!-- 3D Extruded Editorial Cocktail-Bar Serif -->
  <g transform="translate(4.5,5.5)" fill="url(#sideC)">
    <path d="M44 16 H57 V98 H44 V30 L27 37 V32 L44 16 Z"/>
    <rect x="31" y="96" width="39" height="2.4"/>
    <rect x="84" y="16" width="13.5" height="82.4"/>
    <path d="M97.5 58 L145 16 H152 L101 61 Z"/>
    <path d="M113 49 L154 98.4 H137 L104 56 Z"/>
    <rect x="172" y="16" width="12.5" height="82.4"/>
    <path d="M184.5 44 C193 39 203 37.5 214 39 C232 41.5 244 54 244 70 C244 87.5 229 100 209 100 C198 100 190 97 184.5 92 V87 C190 92 197 94.5 206 94.5 C220 94.5 229 83.5 229 69.5 C229 55 220 44 206 44 C197 44 190 47.5 184.5 53 Z"/>
  </g>
  <g fill="url(#faceC)" stroke="#FFFFFF" stroke-opacity="0.45" stroke-width="0.65">
    <path d="M44 16 H57 V98 H44 V30 L27 37 V32 L44 16 Z"/>
    <rect x="31" y="96" width="39" height="2.4"/>
    <rect x="84" y="16" width="13.5" height="82.4"/>
    <rect x="76" y="16" width="29" height="2"/>
    <rect x="76" y="96.4" width="29" height="2"/>
    <path d="M97.5 58 L145 16 H152 L101 61 Z"/>
    <path d="M113 49 L154 98.4 H137 L104 56 Z"/>
    <rect x="172" y="16" width="12.5" height="82.4"/>
    <rect x="165" y="16" width="20" height="2"/>
    <path d="M184.5 44 C193 39 203 37.5 214 39 C232 41.5 244 54 244 70 C244 87.5 229 100 209 100 C198 100 190 97 184.5 92 V87 C190 92 197 94.5 206 94.5 C220 94.5 229 83.5 229 69.5 C229 55 220 44 206 44 C197 44 190 47.5 184.5 53 Z"/>
  </g>
  <!-- 3D Liquid Ruby Drop inside b -->
  <circle cx="207.5" cy="71" r="22" fill="url(#glowC)"/>
  <path d="M207.5 56 C207.5 56 218 66.5 218 73.2 C218 79.3 213.3 84 207.5 84 C201.7 84 197 79.3 197 73.2 C197 66.5 207.5 56 207.5 56 Z" fill="url(#rubyC)" stroke="#FFB5C4" stroke-opacity="0.55" stroke-width="0.75"/>
  <circle cx="204.6" cy="70.2" r="2.2" fill="#FFF3F6" opacity="0.92"/>
</svg>"""

LOGO_URI_A = _svg_uri(LOGO_A_SVG)
LOGO_URI_B = _svg_uri(LOGO_B_SVG)
LOGO_URI_C = _svg_uri(LOGO_C_SVG)

# Extract embedded Outfit @font-face from boss_dashboard_v63.html
m_font = re.search(r"(@font-face\s*\{[\s\S]*?\})", src63)
assert m_font, "Could not find embedded Outfit @font-face"
outfit_font_css = m_font.group(1)

# 1. Update title & add 6.3 clean mini-program-safe stylesheet (.k63-*)
V63_STYLE_BLOCK = f"""
{outfit_font_css}
  /* ==================== 6.3 统一视觉令牌与小程序原生合法样式 (.k63-*) ==================== */
  :root {{
    --k63-obsidian: #060609;
    --k63-surface-1: #0D0D12;
    --k63-surface-2: #13131A;
    --k63-border-hair: rgba(255, 255, 255, 0.075);
    --k63-border-bright: rgba(229, 232, 240, 0.14);
    --k63-platinum: #F4F6FA;
    --k63-silver: #D2D8E8;
    --k63-muted: #9298AA;
    --k63-dim: #63697B;
    --k63-crimson: #C4253D;
    --k63-crimson-deep: #8C1327;
    --k63-crimson-soft: #E5687D;
  }}
  body {{
    background:
      radial-gradient(ellipse 34% 52% at 0% 42%, rgba(196, 37, 61, 0.13) 0%, rgba(196, 37, 61, 0.03) 48%, transparent 76%),
      radial-gradient(ellipse 34% 52% at 100% 58%, rgba(196, 37, 61, 0.13) 0%, rgba(196, 37, 61, 0.03) 48%, transparent 76%),
      radial-gradient(circle at 50% 0%, #170B10 0%, #07070B 45%, #040406 100%) !important;
  }}
  .phone-frame {{
    width: var(--dev-w, 393px) !important;
    height: var(--dev-h, 852px) !important;
    max-height: calc(100vh - 76px) !important;
    border-radius: var(--dev-radius, 46px) !important;
    transition: width 0.22s ease, height 0.22s ease, border-radius 0.22s ease;
  }}
  .vapor-horizon {{
    height: 320px !important;
    background: radial-gradient(ellipse 95% 65% at 50% -2%, rgba(196, 37, 61, 0.34) 0%, rgba(196, 37, 61, 0.12) 42%, transparent 76%) !important;
  }}
  .k63-side-glow-left {{
    position: absolute; top: 24%; left: -95px; width: 210px; height: 420px;
    background: radial-gradient(ellipse at center, rgba(196, 37, 61, 0.26) 0%, rgba(196, 37, 61, 0.09) 46%, transparent 74%);
    pointer-events: none; z-index: 0;
  }}
  .k63-side-glow-right {{
    position: absolute; top: 48%; right: -95px; width: 210px; height: 420px;
    background: radial-gradient(ellipse at center, rgba(196, 37, 61, 0.24) 0%, rgba(196, 37, 61, 0.08) 46%, transparent 74%);
    pointer-events: none; z-index: 0;
  }}

  /* 6.3 Boss Dashboard (MAP: v62/views/BossDashboard.vue) - Adaptive Multi-Device & Unified Bottom Hub */
  .k63-board {{ flex: 1; overflow-y: auto; padding: 4px var(--k63-px, 20px) 10px; display: flex; flex-direction: column; }}
  .k63-board-foot {{ margin-top: auto; padding-top: 0; flex-shrink: 0; }}
  .k63-hero {{ margin-bottom: 11px; flex-shrink: 0; }}
  .k63-top-row {{ display: flex; align-items: center; height: var(--cap-h, 28px); padding-right: var(--cap-right, 102px); }}
  .k63-range-pills {{
    display: inline-flex; align-items: center; height: var(--cap-h, 28px); padding: 2.5px; border-radius: 999px;
    background: rgba(255, 255, 255, 0.055); border: 0.5px solid rgba(255, 255, 255, 0.11);
  }}
  .k63-range-pill {{
    border: none; background: transparent; color: var(--k63-muted);
    font-size: 11.5px; height: 23px; line-height: 1; padding: 0 var(--k63-pill-px, 11.5px); border-radius: 999px; cursor: pointer;
    display: inline-flex; align-items: center; justify-content: center;
    font-family: inherit; white-space: nowrap; transition: all 0.18s ease;
  }}
  .k63-range-pill-on {{ background: var(--k63-platinum); color: var(--k63-obsidian); font-weight: 600; }}
  .k63-hero-main {{ display: flex; align-items: stretch; justify-content: space-between; margin-top: 12px; gap: 12px; }}
  .k63-hero-btn {{
    cursor: pointer; text-align: left; background: none; border: none; padding: 0; font-family: inherit;
    display: flex; flex-direction: column; justify-content: space-between;
  }}
  .k63-hero-kicker {{ display: inline-flex; align-items: center; gap: 4px; font-size: 12px; line-height: 16px; height: 16px; letter-spacing: 0.02em; color: var(--k63-muted); margin-bottom: 6px; }}
  .k63-hero-fig {{
    font-size: var(--k63-hero-fs, 46px); line-height: 0.96; font-weight: 500; letter-spacing: -0.035em;
    background: linear-gradient(180deg, #FFFFFF 0%, #DDE3F0 64%, #A5AEBF 100%);
    -webkit-background-clip: text; -webkit-text-fill-color: transparent;
  }}
  .k63-hero-yen {{ font-size: 24px; font-weight: 400; margin-right: 3px; vertical-align: 2px; opacity: 0.8; }}
  .phone-frame.dev-narrow {{
    --k63-px: 15px;
    --k63-pill-px: 9px;
    --k63-hero-fs: 40px;
    --cap-right: 98px;
  }}
  .phone-frame.dev-narrow .k63-topup-val {{ font-size: 25px; }}
  .phone-frame.dev-narrow .k63-submeta {{ font-size: 11.5px; }}
  .phone-frame.dev-narrow .k63-dot-btn {{ font-size: 10.5px; padding: 3px 3.5px; gap: 3px; }}
  .phone-frame.dev-narrow .k63-tbl-grid {{ padding: 10px 13px 16px; gap: 8px; }}
  .phone-frame.dev-narrow .k63-podium-sub {{ gap: 8px; }}
  .phone-frame.dev-narrow .k63-tp-sep {{ padding-left: 8px; }}
  .phone-frame.dev-narrow .k63-medal-num {{ width: 18px; height: 18px; font-size: 10.5px; margin-right: 5px; }}
  .phone-frame.dev-narrow .k63-runner-name {{ font-size: 13px; }}
  .phone-frame.dev-narrow .k63-runner-amt {{ font-size: 14.5px; }}
  .phone-frame.dev-narrow .k63-cmp-chip {{ padding: 5.5px 7px; font-size: 10px; }}
  .phone-frame.dev-narrow .k63-cmp-val {{ font-size: 11px; }}
  .phone-frame.dev-compact .k63-hero {{ margin-bottom: 8px; }}
  .phone-frame.dev-compact .k63-hero-main {{ margin-top: 8px; }}
  .phone-frame.dev-compact .k63-ch-card {{ margin-top: 9px; }}
  .phone-frame.dev-compact .k63-canvas-wrap {{ height: 92px; }}
  .phone-frame.dev-tall .k63-canvas-wrap {{ height: 132px; }}
  .phone-frame.dev-tall .k63-hero {{ margin-bottom: 14px; }}
  .phone-frame.dev-tall .k63-ch-card {{ margin-top: 14px; }}
  .k63-topup-btn {{
    cursor: pointer; text-align: right; background: transparent; border: none;
    border-left: 0.5px solid rgba(229, 232, 240, 0.14); padding: 0 0 0 14px;
    font-family: inherit; flex-shrink: 0;
    display: flex; flex-direction: column; justify-content: space-between; align-items: flex-end;
  }}
  .k63-topup-kicker {{ display: inline-flex; align-items: center; gap: 3px; font-size: 12px; line-height: 16px; height: 16px; color: var(--k63-muted); }}
  .k63-topup-val {{
    font-size: 30px; line-height: 0.96; font-weight: 500; letter-spacing: -0.025em;
    background: linear-gradient(180deg, #FFFFFF 0%, #D6DDEA 100%);
    -webkit-background-clip: text; -webkit-text-fill-color: transparent;
  }}
  .k63-subline {{ display: flex; align-items: center; justify-content: space-between; margin-top: 10px; gap: 6px; }}
  .k63-submeta {{ display: inline-flex; align-items: center; gap: 5px; font-size: 12px; color: var(--k63-muted); cursor: pointer; white-space: nowrap; }}
  .k63-floating-pill {{
    font-size: 11px; color: var(--k63-silver); padding: 3px 9px; border-radius: 999px;
    background: rgba(255, 255, 255, 0.045); border: 0.5px solid var(--k63-border-hair); white-space: nowrap; cursor: pointer;
  }}

  /* 2+3 Architectural Channel Instrument (Upgraded with Optical Spectrum Bar & Subtle Kinetic Sheen) */
  @keyframes k63ChSheen {{
    0% {{ transform: translateX(-120%); opacity: 0; }}
    18% {{ opacity: 0.9; }}
    55% {{ transform: translateX(340%); opacity: 0; }}
    100% {{ transform: translateX(340%); opacity: 0; }}
  }}
  @keyframes k63DotBreathe {{
    0%, 100% {{ opacity: 0.72; transform: scale(1); }}
    50% {{ opacity: 1; transform: scale(1.22); }}
  }}
  .k63-ch-card {{
    margin-top: 12px; border-radius: 18px; position: relative;
    background: radial-gradient(ellipse 55% 80% at 12% 0%, rgba(244, 246, 250, 0.065), transparent 65%),
                radial-gradient(ellipse 45% 70% at 92% 100%, rgba(196, 37, 61, 0.075), transparent 65%),
                linear-gradient(180deg, rgba(22, 23, 31, 0.84) 0%, rgba(12, 12, 18, 0.90) 100%);
    border: 0.5px solid rgba(255, 255, 255, 0.095);
    box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.1), 0 8px 22px rgba(0, 0, 0, 0.28);
    overflow: hidden; cursor: pointer;
  }}
  .k63-ch-spectrum {{
    position: relative; width: 100%; height: 2.5px; display: flex; gap: 1.5px;
    background: rgba(255, 255, 255, 0.05); overflow: hidden;
  }}
  .k63-ch-spectrum::after {{
    content: ''; position: absolute; top: 0; bottom: 0; left: 0; width: 32%;
    background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.9), transparent);
    animation: k63ChSheen 4.8s cubic-bezier(0.4, 0, 0.2, 1) infinite;
    pointer-events: none;
  }}
  .k63-ch-seg {{ height: 100%; transition: width 0.65s cubic-bezier(0.22, 1, 0.36, 1); }}
  .k63-ch-seg-wx {{ background: linear-gradient(90deg, rgba(235, 239, 248, 0.72), #FFFFFF); }}
  .k63-ch-seg-ali {{ background: #82AEF8; }}
  .k63-ch-seg-cash {{ background: #7D879E; }}
  .k63-ch-seg-grp {{ background: #E55A74; }}
  .k63-ch-seg-card {{ background: #EE9560; }}

  .k63-ch-pri {{ display: grid; grid-template-columns: repeat(2, 1fr); }}
  .k63-ch-pri-cell {{ padding: 11px 14px 10.5px; position: relative; transition: background 0.18s ease; }}
  .k63-ch-pri-cell:hover {{ background: rgba(255, 255, 255, 0.025); }}
  .k63-ch-pri-sep {{ border-left: 0.5px solid var(--k63-border-hair); }}
  .k63-ch-pri-head {{ display: flex; align-items: center; justify-content: space-between; }}
  .k63-ch-label-wrap {{ display: inline-flex; align-items: center; gap: 5.5px; }}
  .k63-ch-dot {{ width: 5.5px; height: 5.5px; border-radius: 50%; flex-shrink: 0; }}
  .k63-ch-dot-wx {{ background: #F4F6FA; box-shadow: 0 0 7px rgba(244, 246, 250, 0.85); animation: k63DotBreathe 3.2s ease-in-out infinite; }}
  .k63-ch-dot-ali {{ background: #82AEF8; box-shadow: 0 0 7px rgba(130, 174, 248, 0.75); }}
  .k63-ch-dot-cash {{ background: #8B95AC; }}
  .k63-ch-dot-grp {{ background: #E55A74; box-shadow: 0 0 6px rgba(229, 90, 116, 0.65); }}
  .k63-ch-dot-card {{ background: #EE9560; box-shadow: 0 0 6px rgba(238, 149, 96, 0.65); }}
  .k63-ch-pri-name {{ font-size: 11px; color: #B4BCCF; }}
  .k63-ch-pri-pct {{ font-size: 10.5px; color: var(--k63-dim); }}
  .k63-ch-pri-val {{
    margin-top: 4px; font-size: 19.5px; line-height: 1.12; font-weight: 500; letter-spacing: -0.02em;
    background: linear-gradient(180deg, #FFFFFF 0%, #D6DDEA 100%);
    -webkit-background-clip: text; -webkit-text-fill-color: transparent;
  }}
  .k63-ch-track {{ margin-top: 8px; height: 2.5px; border-radius: 99px; background: rgba(255, 255, 255, 0.065); overflow: hidden; position: relative; }}
  .k63-ch-fill-wx {{
    height: 100%; border-radius: 99px; position: relative; overflow: hidden;
    background: linear-gradient(90deg, rgba(229, 232, 240, 0.45) 0%, #FFFFFF 100%);
    box-shadow: 0 0 8px rgba(244, 246, 250, 0.45);
    transition: width 0.65s cubic-bezier(0.22, 1, 0.36, 1);
  }}
  .k63-ch-fill-ali {{
    height: 100%; border-radius: 99px; position: relative; overflow: hidden;
    background: linear-gradient(90deg, rgba(114, 162, 245, 0.45) 0%, #9CC2FF 100%);
    box-shadow: 0 0 8px rgba(130, 174, 248, 0.4);
    transition: width 0.65s cubic-bezier(0.22, 1, 0.36, 1);
  }}
  .k63-ch-fill-wx::after, .k63-ch-fill-ali::after {{
    content: ''; position: absolute; top: 0; bottom: 0; left: 0; width: 45%;
    background: linear-gradient(90deg, transparent, rgba(255,255,255,0.85), transparent);
    animation: k63ChSheen 3.8s ease-in-out infinite;
  }}
  .k63-ch-sec {{ display: grid; grid-template-columns: repeat(3, 1fr); border-top: 0.5px solid var(--k63-border-hair); background: rgba(255, 255, 255, 0.018); }}
  .k63-ch-sec-cell {{ padding: 9px 13px 9.5px; display: flex; flex-direction: column; gap: 3px; transition: background 0.18s ease; }}
  .k63-ch-sec-cell:hover {{ background: rgba(255, 255, 255, 0.025); }}
  .k63-ch-sec-name {{ font-size: 10.5px; color: #9EA6BA; white-space: nowrap; }}
  .k63-ch-sec-val {{ font-size: 14.5px; font-weight: 500; color: #E5E9F2; letter-spacing: -0.015em; }}
  .k63-ch-mini-track {{ margin-top: 2px; height: 1.5px; border-radius: 99px; background: rgba(255,255,255,0.06); overflow: hidden; }}
  .k63-ch-mini-fill {{ height: 100%; border-radius: 99px; transition: width 0.65s cubic-bezier(0.22, 1, 0.36, 1); }}

  /* 60fps Optical-Fiber Pulse Card - Elastic Middle Canvas for All Phone Heights */
  .k63-pulse-card {{
    position: relative; padding: 12px 14px 10px; border-radius: 18px;
    background: radial-gradient(ellipse 60% 80% at 92% 38%, rgba(196, 37, 61, 0.11), transparent 70%),
                linear-gradient(180deg, rgba(21, 20, 27, 0.84) 0%, rgba(11, 11, 16, 0.90) 100%);
    border: 0.5px solid rgba(255, 255, 255, 0.085);
    box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.09);
    margin-bottom: 11px;
    flex: 1; min-height: 182px; max-height: 265px;
    display: flex; flex-direction: column;
  }}
  .k63-pulse-head {{ display: flex; align-items: center; justify-content: space-between; font-size: 12px; color: var(--k63-muted); margin-bottom: 8px; gap: 6px; }}
  .k63-pulse-readout {{ font-size: 11px; color: var(--k63-platinum); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }}
  .k63-pulse-readout-idle {{ color: var(--k63-dim); }}
  .k63-pulse-readout-down {{ color: var(--k63-crimson-soft); }}
  .k63-cmp-row {{ display: flex; align-items: center; gap: 7px; margin-bottom: 8px; }}
  .k63-cmp-chip {{
    flex: 1; display: inline-flex; align-items: center; justify-content: space-between; gap: 4px;
    padding: 6px 10px; border-radius: 10px; border: 0.5px solid rgba(255, 255, 255, 0.06);
    background: rgba(255, 255, 255, 0.02); color: var(--k63-muted); font-size: 10.5px;
    cursor: pointer; font-family: inherit; white-space: nowrap; transition: all 0.16s ease;
  }}
  .k63-cmp-chip-on {{ border-color: rgba(229, 232, 240, 0.22); background: rgba(255, 255, 255, 0.055); color: var(--k63-silver); }}
  .k63-cmp-dash {{ display: inline-block; width: 8px; height: 0; border-top: 1.2px dashed rgba(207, 214, 230, 0.25); margin-right: 4px; vertical-align: middle; }}
  .k63-cmp-chip-on .k63-cmp-dash {{ border-top-color: rgba(229, 232, 240, 0.85); }}
  .k63-cmp-val {{ font-size: 11.5px; font-weight: 500; color: var(--k63-platinum); }}
  .k63-cmp-val-down {{ color: var(--k63-crimson-soft); }}
  .k63-cmp-pct {{ font-size: 9.5px; color: var(--k63-muted); margin-left: 3px; }}
  .k63-canvas-wrap {{ position: relative; width: 100%; flex: 1; min-height: 92px; cursor: crosshair; touch-action: none; }}
  .k63-pulse-foot {{
    display: flex; align-items: center; justify-content: space-between;
    margin-top: 6px; padding-top: 8px; border-top: 0.5px solid rgba(255, 255, 255, 0.055);
    font-size: 10.5px; color: var(--k63-dim);
  }}
  .k63-trend-bars {{ display: inline-flex; align-items: flex-end; gap: 2.5px; height: 11px; margin-right: 6px; vertical-align: middle; }}
  .k63-trend-bar {{ width: 2px; border-radius: 1px; background: rgba(207, 214, 230, 0.28); }}
  .k63-trend-mid {{ background: rgba(207, 214, 230, 0.52); }}
  .k63-trend-hot {{ background: linear-gradient(180deg, #FF8FA3 0%, #C4253D 100%); box-shadow: 0 0 6px rgba(229, 75, 102, 0.55); }}
  .k63-surge-tag {{
    position: absolute; right: 8px; top: 4px; font-size: 10.5px; font-weight: 600; color: #FFF5F7;
    background: linear-gradient(180deg, rgba(196,37,61,0.92), rgba(140,19,39,0.92));
    padding: 2px 8px; border-radius: 999px; border: 0.5px solid rgba(255,190,200,0.45);
    pointer-events: none; opacity: 0; transform: translateY(6px) scale(0.92);
    transition: all 0.35s cubic-bezier(0.22, 1, 0.36, 1); z-index: 5;
  }}
  .k63-surge-pop {{ opacity: 1; transform: translateY(-4px) scale(1); }}

  /* Risk Strip */
  .k63-risk-strip {{
    width: 100%; display: flex; align-items: center; justify-content: space-between;
    padding: 10.5px 14px; border-radius: 16px;
    background: linear-gradient(90deg, rgba(196, 37, 61, 0.14) 0%, rgba(196, 37, 61, 0.05) 100%);
    border: 0.5px solid rgba(196, 37, 61, 0.34); margin-bottom: 9px; cursor: pointer;
  }}
  .k63-risk-dot {{ width: 7px; height: 7px; border-radius: 50%; background: var(--k63-crimson); box-shadow: 0 0 10px rgba(196, 37, 61, 0.9); flex-shrink: 0; }}

  /* ==================== 「招客」 Sub-Screen & Full-Screen Darkroom Invitation (3-Cut Final) ==================== */
  .k63-rc-entry-bar {{
    margin: 2px 14px 6px; padding: 8.5px 12px; border-radius: 13px;
    background: linear-gradient(180deg, rgba(20, 20, 28, 0.92) 0%, rgba(12, 12, 17, 0.96) 100%);
    border: 0.5px solid rgba(255, 255, 255, 0.09);
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    font-size: 11.5px; color: #CFD6E6; cursor: pointer; flex-shrink: 0;
  }}
  .k63-rc-entry-bar-board {{
    width: 100%; margin: 0 0 8px; padding: 9px 13px; border-radius: 15px;
  }}
  .k63-rc-shell {{
    flex: 1; display: flex; flex-direction: column; min-height: 0; overflow: hidden; position: relative;
  }}
  /* Topbar: 0px horizontal alignment with WeChat Capsule */
  .k63-rc-topbar {{
    padding: 4px var(--cap-right, 108px) 8px 14px;
    min-height: calc(var(--cap-h, 28px) + 12px);
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    flex-shrink: 0;
  }}
  .k63-rc-back {{
    width: 28px; height: 28px; border-radius: 50%; flex-shrink: 0;
    background: rgba(255, 255, 255, 0.055); border: 0.5px solid rgba(255, 255, 255, 0.10);
    color: #E5E8F0; font-size: 16px; line-height: 1;
    display: inline-flex; align-items: center; justify-content: center; cursor: pointer;
  }}
  .k63-rc-tabs {{
    display: flex; align-items: center; gap: 15px; min-width: 0;
  }}
  .k63-rc-tab {{
    position: relative; padding: 3px 0 6px; font-size: 13.5px; font-weight: 400;
    color: #70778C; background: transparent; cursor: pointer;
    display: inline-flex; align-items: center; gap: 4px; white-space: nowrap;
    transition: color 0.18s;
  }}
  .k63-rc-tab-on {{
    color: #F4F6FA; font-weight: 600;
  }}
  /* Platinum silver indicator (NOT crimson — preserves 90/8/2 single crimson rule!) */
  .k63-rc-tab-on::after {{
    content: ''; position: absolute; left: 0; right: 0; bottom: -1px;
    height: 1.8px; border-radius: 99px;
    background: #E5E8F0;
  }}
  .k63-rc-tab-cnt {{
    font-size: 11px; font-weight: 500; color: #7C849A;
  }}
  .k63-rc-tab-on .k63-rc-tab-cnt {{
    color: #CFD6E6;
  }}
  .k63-rc-scope {{
    font-size: 11px; color: #9DA5BA; padding: 3px 8px; border-radius: 999px;
    background: rgba(255, 255, 255, 0.045); border: 0.5px solid rgba(255, 255, 255, 0.09);
    white-space: nowrap; cursor: pointer; flex-shrink: 0;
  }}
  .k63-rc-scroll {{
    flex: 1; min-height: 0; overflow-y: auto; padding: 6px 16px 28px;
    display: flex; flex-direction: column; gap: 12px;
  }}
  /* Honest Factual Progress Strip (Zero Unverified Big Revenue Number) */
  .k63-rc-summary {{
    padding: 4px 2px 10px;
    border-bottom: 0.5px solid rgba(255, 255, 255, 0.065);
    display: flex; align-items: center; justify-content: space-between; gap: 10px;
  }}
  .k63-rc-summary-txt {{
    font-size: 12px; color: #8F97AD;
  }}
  .k63-rc-cold-toggle {{
    padding: 4px 10px; border-radius: 999px; font-size: 11px; color: #9DA5BA;
    background: rgba(255, 255, 255, 0.04); border: 0.5px solid rgba(255, 255, 255, 0.09);
    cursor: pointer; white-space: nowrap; flex-shrink: 0;
  }}
  .k63-rc-cold-toggle-on {{
    background: rgba(244, 246, 250, 0.14); border-color: rgba(244, 246, 250, 0.30); color: #F4F6FA;
  }}
  @keyframes k63RcPulse {{ 0%, 100% {{ opacity: 0.55; transform: scale(0.9); }} 50% {{ opacity: 1; transform: scale(1.16); }} }}
  .k63-rc-dot {{
    width: 6px; height: 6px; border-radius: 50%; background: #E53955;
    box-shadow: 0 0 9px rgba(229, 57, 85, 0.9);
    animation: k63RcPulse 2.4s ease-in-out infinite; flex-shrink: 0;
  }}
  .k63-rc-rescue {{
    border-radius: 15px; padding: 10px 13px;
    background: rgba(255, 255, 255, 0.04);
    border: 0.5px solid rgba(255, 255, 255, 0.12);
    display: flex; align-items: center; justify-content: space-between; gap: 10px;
  }}
  .k63-rc-rescue-btn {{
    padding: 4.5px 10px; border-radius: 999px; font-size: 11px; font-weight: 500;
    background: rgba(255, 255, 255, 0.07); border: 0.5px solid rgba(255, 255, 255, 0.16);
    color: #F4F6FA; cursor: pointer; white-space: nowrap; flex-shrink: 0;
  }}
  .k63-rc-rescue-btn-on {{
    background: #E5E8F0; border-color: transparent; color: #060609;
  }}
  /* Unified Minimal List Panel */
  .k63-rc-list {{
    border-radius: 20px; overflow: hidden;
    background: linear-gradient(180deg, rgba(19, 19, 26, 0.90) 0%, rgba(11, 11, 16, 0.97) 100%);
    border: 0.5px solid rgba(255, 255, 255, 0.085);
    box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.07);
  }}
  .k63-rc-item {{
    border-bottom: 0.5px solid rgba(255, 255, 255, 0.06);
  }}
  .k63-rc-item:last-child {{ border-bottom: none; }}
  .k63-rc-row {{
    padding: 15px 15px; display: flex; align-items: center; justify-content: space-between; gap: 12px;
    cursor: pointer; transition: background 0.15s;
  }}
  .k63-rc-row:hover {{ background: rgba(255, 255, 255, 0.025); }}
  .k63-rc-name {{
    font-size: 15px; font-weight: 600; color: #F4F6FA; letter-spacing: 0.01em;
  }}
  .k63-rc-owner {{
    font-size: 10px; padding: 1.5px 6px; border-radius: 999px; margin-left: 7px;
    background: rgba(255, 255, 255, 0.055); border: 0.5px solid rgba(255, 255, 255, 0.10);
    color: #9DA5BA; white-space: nowrap;
  }}
  .k63-rc-fact {{
    font-size: 12px; color: #9098AE; margin-top: 4px;
    white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
  }}
  .k63-rc-expand {{
    padding: 0 15px 14px; display: flex; flex-direction: column; gap: 9px;
  }}
  .k63-rc-quote {{
    padding: 9px 11px; border-radius: 12px;
    background: rgba(6, 6, 9, 0.58);
    border: 0.5px solid rgba(255, 255, 255, 0.06);
    font-size: 11.5px; line-height: 1.5; color: #C9D0E0;
  }}
  .k63-rc-links {{
    display: flex; align-items: center; gap: 16px;
  }}
  .k63-rc-link {{
    font-size: 11.5px; color: #8D94AA; background: transparent; cursor: pointer;
    padding: 2px 0; white-space: nowrap; transition: color 0.15s;
  }}
  .k63-rc-link:hover {{ color: #F4F6FA; }}
  .k63-rc-btn-pri {{
    padding: 7.5px 15px; border-radius: 999px; font-size: 12px; font-weight: 500;
    background: linear-gradient(135deg, #D52B46 0%, #8E1327 100%);
    border: 0.5px solid rgba(255, 174, 190, 0.36); color: #FFFFFF;
    box-shadow: 0 4px 14px rgba(196, 37, 61, 0.28);
    cursor: pointer; white-space: nowrap; flex-shrink: 0;
  }}
  .k63-rc-btn-silver {{
    padding: 7.5px 15px; border-radius: 999px; font-size: 12px; font-weight: 500;
    background: rgba(255, 255, 255, 0.07);
    border: 0.5px solid rgba(255, 255, 255, 0.15);
    color: #E5E8F0; cursor: pointer; white-space: nowrap; flex-shrink: 0;
  }}
  .k63-rc-btn-ghost {{
    padding: 6px 12px; border-radius: 999px; font-size: 11px; color: #C5CCDC;
    background: rgba(255, 255, 255, 0.055); border: 0.5px solid rgba(255, 255, 255, 0.11);
    cursor: pointer; white-space: nowrap; flex-shrink: 0;
  }}
  .k63-rc-status-wait {{
    font-size: 11px; color: #8D95AA; white-space: nowrap;
  }}
  .k63-rc-status-booked {{
    font-size: 11px; padding: 2.5px 9px; border-radius: 999px;
    background: rgba(156, 231, 184, 0.12); border: 0.5px solid rgba(156, 231, 184, 0.32);
    color: #9CE7B8; white-space: nowrap; font-weight: 500;
  }}
  .k63-rc-done {{
    border-radius: 20px; padding: 28px 20px; text-align: center;
    background: rgba(16, 16, 22, 0.85); border: 0.5px solid rgba(255, 255, 255, 0.075);
    display: flex; flex-direction: column; align-items: center; gap: 10px;
  }}
  /* WeChat 5:4 Photo Share Card Preview */
  .k63-wx-card {{
    border-radius: 18px; overflow: hidden;
    background: #171720; border: 0.5px solid rgba(255, 255, 255, 0.11);
  }}
  .k63-wx-cover-wrap {{
    position: relative; width: 100%; height: 162px; overflow: hidden; background: #08080C;
  }}
  .k63-wx-cover-img {{
    width: 100%; height: 100%; object-fit: cover; display: block;
  }}
  .k63-wx-cover-scrim {{
    position: absolute; inset: 0;
    background: linear-gradient(180deg, rgba(6, 6, 9, 0.08) 0%, rgba(6, 6, 9, 0.62) 100%);
  }}
  .k63-wx-cover-cap {{
    position: absolute; left: 12px; right: 12px; bottom: 10px;
    font-size: 11px; color: rgba(244, 246, 250, 0.88);
  }}
  /* True Full-Screen Edge-to-Edge Darkroom Guest Invitation (ZERO Card-in-Card, ZERO Capsule Clash) */
  .k63-inv-full {{
    position: relative; flex: 1; min-height: 0; overflow: hidden;
    display: flex; flex-direction: column; justify-content: space-between;
    background: #060609;
  }}
  .k63-inv-bg-wrap {{
    position: absolute; top: -54px; left: 0; right: 0; height: 66%; overflow: hidden; pointer-events: none;
  }}
  .k63-inv-bg-img {{
    width: 100%; height: 100%; object-fit: cover; object-position: center 45%; display: block;
  }}
  .k63-inv-bg-scrim {{
    position: absolute; inset: 0;
    background:
      linear-gradient(180deg, rgba(6, 6, 9, 0.56) 0%, rgba(6, 6, 9, 0.10) 32%, rgba(6, 6, 9, 0.72) 74%, #060609 100%);
  }}
  .k63-inv-full-top {{
    position: relative; z-index: 2;
    padding: 4px var(--cap-right, 108px) 8px 16px;
    min-height: calc(var(--cap-h, 28px) + 12px);
    display: flex; align-items: center; gap: 10px;
  }}
  .k63-inv-full-body {{
    position: relative; z-index: 2;
    padding: 0 22px 34px;
    display: flex; flex-direction: column;
  }}
  .k63-inv-live-line {{
    font-size: 12.5px; color: #CFD6E6; letter-spacing: 0.03em;
    display: flex; align-items: center; gap: 7px;
  }}
  .k63-inv-headline {{
    margin-top: 10px; font-size: 21px; line-height: 1.35; font-weight: 600; color: #F4F6FA;
    letter-spacing: 0.01em;
  }}
  .k63-inv-whisper {{
    margin-top: 10px; font-size: 12.5px; color: #969EB4; line-height: 1.5;
  }}
  .k63-inv-foot-links {{
    margin-top: 18px;
    display: flex; align-items: center; justify-content: center; gap: 18px;
    font-size: 12px; color: #8F97AD;
  }}
  .k63-inv-foot-btn {{
    background: transparent; color: inherit; cursor: pointer; padding: 4px 0; white-space: nowrap;
  }}
  .k63-inv-foot-btn:hover {{ color: #F4F6FA; }}
  .k63-inv-foot-btn-on {{ color: #9CE7B8; }}
  .k63-inv-foot-sep {{ color: rgba(255, 255, 255, 0.18); }}
  .k63-inv-pill {{
    flex: 1; padding: 8.5px 0; border-radius: 12px; text-align: center; font-size: 12px;
    color: #9DA5BA; background: rgba(255, 255, 255, 0.045);
    border: 0.5px solid rgba(255, 255, 255, 0.10); cursor: pointer;
  }}
  .k63-inv-pill-on {{
    background: #F0F3FA; border-color: transparent; color: #060609; font-weight: 600;
  }}
  .k63-rc-mini-logo {{
    width: 18px; height: 18px; border-radius: 50%; flex-shrink: 0;
    background: linear-gradient(135deg, #D52B46 0%, #8E1327 100%);
    color: #FFFFFF; font-size: 8.5px; font-weight: 700;
    display: inline-flex; align-items: center; justify-content: center;
  }}
  .k63-rc-avatar {{
    width: 36px; height: 36px; border-radius: 50%; flex-shrink: 0;
    background: #1C1E2A; border: 0.5px solid rgba(255, 255, 255, 0.14);
    color: #E5E8F0; font-size: 13px; font-weight: 600;
    display: inline-flex; align-items: center; justify-content: center;
  }}
  .phone-frame.dev-compact .k63-inv-headline {{ font-size: 20px; }}
  .phone-frame.dev-compact .k63-inv-full-body {{ padding: 0 18px 22px; }}
  .phone-frame.dev-narrow .k63-rc-topbar {{ padding-left: 12px; gap: 6px; }}
  .phone-frame.dev-narrow .k63-rc-tabs {{ gap: 11px; }}
  .phone-frame.dev-narrow .k63-rc-tab {{ font-size: 12.5px; }}
  .phone-frame.dev-narrow .k63-rc-scroll {{ padding-left: 14px; padding-right: 14px; }}

  /* Locker Wake-Up Queue (SevenRooms x Linear Clienteling Pattern) */
  .k63-wake-seg {{ display: flex; gap: 4px; padding: 3px; border-radius: 999px; background: rgba(255,255,255,0.045); border: 0.5px solid var(--k63-border-hair); }}
  .k63-wake-tab {{ flex: 1; padding: 5px 0; border-radius: 999px; font-size: 10.5px; color: var(--k63-muted); text-align: center; cursor: pointer; white-space: nowrap; transition: all 0.16s; }}
  .k63-wake-tab-on {{ background: var(--k63-platinum); color: var(--k63-obsidian); font-weight: 600; }}
  .k63-wake-row {{
    display: flex; align-items: center; justify-content: space-between; gap: 10px;
    padding: 10px 12px; border-radius: 15px;
    background: linear-gradient(180deg, rgba(20, 20, 27, 0.88) 0%, rgba(12, 12, 17, 0.96) 100%);
    border: 0.5px solid var(--k63-border-hair); cursor: pointer; transition: border-color 0.16s;
  }}
  .k63-wake-row:hover {{ border-color: var(--k63-border-bright); }}
  .k63-wake-av {{
    width: 30px; height: 30px; border-radius: 50%; flex-shrink: 0;
    background: linear-gradient(145deg, #252532 0%, #13131B 100%);
    border: 0.5px solid rgba(255, 255, 255, 0.16);
    display: flex; align-items: center; justify-content: center;
    font-size: 11.5px; font-weight: 500; color: var(--k63-platinum);
  }}
  .k63-wake-owner {{ font-size: 9.5px; padding: 1px 5.5px; border-radius: 99px; background: rgba(255,255,255,0.06); color: var(--k63-muted); }}
  .k63-phone-pill {{
    display: inline-flex; align-items: center; gap: 5px;
    padding: 2px 9px; border-radius: 999px;
    background: rgba(255,255,255,0.048); border: 0.5px solid rgba(255,255,255,0.1);
    color: var(--k63-silver); font-size: 11px; cursor: pointer;
  }}
  .k63-wake-batch {{
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    padding-top: 11px; border-top: 0.5px solid var(--k63-border-hair);
  }}

  /* 6.3 Ultra-Clean Single-Row Status Legend + 6-State Luxury Dark-Glass Grid (MAP: v62/views/TablesView.vue) */
  .k63-area-top {{
    padding: 4px var(--k63-px, 16px) 6px;
    padding-right: var(--cap-right, 112px); /* strict WeChat capsule safe area */
    height: calc(var(--cap-h, 28px) + 10px);
    display: flex; align-items: center; gap: 15px; overflow-x: auto;
  }}
  .k63-area-btn {{
    font-size: 13px; padding-bottom: 5px; flex-shrink: 0; color: #6B7184;
    border-bottom: 1.5px solid transparent; transition: all 0.16s; cursor: pointer; white-space: nowrap;
  }}
  .k63-area-btn-on {{
    color: #F4F6FA; font-weight: 600; border-bottom-color: #E53955;
  }}

  /* Single-Row Frameless Status Legend / Filter Strip (All 6 states in ONE clean row!) */
  .k63-status-row {{
    margin: 0 16px; padding: 9px 0 10px;
    border-top: 0.5px solid rgba(255, 255, 255, 0.065);
    border-bottom: 0.5px solid rgba(255, 255, 255, 0.065);
    display: flex; align-items: center; justify-content: space-between; gap: 2px;
  }}
  .k63-dot-btn {{
    display: inline-flex; align-items: center; gap: 4px; padding: 3px 5px;
    border-radius: 999px; font-size: 11px; color: #9DA4B8; cursor: pointer;
    transition: all 0.15s; white-space: nowrap; flex-shrink: 0;
  }}
  .k63-dot-btn-on {{ background: rgba(255, 255, 255, 0.1); color: #FFFFFF; }}
  .k63-dot {{ width: 6.5px; height: 6.5px; border-radius: 50%; flex-shrink: 0; display: inline-block; }}
  .k63-dot-red {{ background: #FF4D6D; box-shadow: 0 0 8px rgba(255, 77, 109, 0.72); }}
  .k63-dot-amber {{ background: #F0B44C; box-shadow: 0 0 8px rgba(240, 180, 76, 0.68); }}
  .k63-dot-blue {{ background: #5C9BFF; box-shadow: 0 0 8px rgba(92, 155, 255, 0.65); }}
  .k63-dot-purple {{ background: #B088FF; box-shadow: 0 0 8px rgba(176, 136, 255, 0.62); }}
  .k63-dot-frost {{ background: transparent; border: 1.5px dashed #F4F6FA; width: 7.5px; height: 7.5px; box-shadow: 0 0 6px rgba(244, 246, 250, 0.45); }}
  .k63-dot-empty {{ background: #4C5264; }}

  .k63-cash-bar {{
    margin: 8px 16px 0; padding: 6px 11px; border-radius: 999px;
    background: rgba(229, 57, 85, 0.14); border: 0.5px solid rgba(255, 92, 122, 0.45);
    display: flex; align-items: center; justify-content: space-between; cursor: pointer;
    font-size: 11px; color: #FF8DA3;
  }}

  .k63-empty-id {{ color: #B4BCCF; }}
  .k63-empty-sub {{ color: #7E869A; }}
  .k63-red-badge {{ color: #FF7892; font-weight: 600; }}
  .k63-red-sub {{ font-size: 10px; color: #FF8DA3; margin-top: 2px; }}
  .k63-amber-badge {{ color: #F9CF7E; font-weight: 600; }}
  .k63-amber-sub {{ font-size: 10px; color: #F0B44C; margin-top: 2px; }}
  .k63-blue-badge {{ color: #90BCFF; font-weight: 500; }}
  .k63-blue-sub {{ font-size: 10px; color: #7AAEFF; margin-top: 2px; }}
  .k63-purple-pill {{ font-size: 9px; padding: 2px 5.5px; border-radius: 5px; background: rgba(169, 130, 255, 0.22); color: #D7C2FF; border: 0.5px solid rgba(176, 136, 255, 0.45); }}
  .k63-purple-sub {{ font-size: 10px; color: #C1A4FF; margin-top: 3px; }}
  .k63-frost-badge {{ color: #F4F6FA; font-weight: 600; }}
  .k63-frost-sub {{ font-size: 10px; color: #E5E8F0; margin-top: 3px; }}
  .k63-min-track {{ width: 100%; height: 2.5px; border-radius: 99px; background: rgba(255, 255, 255, 0.12); margin-top: 7px; overflow: hidden; }}
  .k63-min-done {{ height: 100%; background: #85B8FF; border-radius: 99px; }}
  .k63-min-ing {{ height: 100%; background: #FF5272; border-radius: 99px; }}

  .k63-tbl-grid {{
    flex: 1; overflow-y: auto; padding: 12px 16px 18px;
    display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px; align-content: start;
  }}
  .k63-tbl-card {{
    height: 152px; padding: 13px 11.5px 12px; border-radius: 18px;
    text-align: left; display: flex; flex-direction: column; justify-content: space-between;
    position: relative; overflow: hidden; cursor: pointer; transition: transform 0.12s ease;
  }}
  .k63-tbl-card:active {{ transform: scale(0.97); }}
  /* 1. 空台 - Elevated matte brushed obsidian-slate (clearly legible yet calmly recessed!) */
  .k63-tbl-empty {{
    background: linear-gradient(168deg, rgba(32, 34, 44, 0.82) 0%, rgba(17, 18, 25, 0.95) 100%);
    border: 0.5px solid rgba(207, 214, 230, 0.17);
    box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.1);
  }}
  /* 2. 开台 (刚开台未点酒) - Warm Amber Gold (YELLOW) */
  .k63-tbl-opened {{
    background: linear-gradient(165deg, rgba(240, 180, 76, 0.27) 0%, rgba(24, 18, 10, 0.97) 74%);
    border: 0.5px solid rgba(247, 202, 116, 0.52);
    box-shadow: inset 0 2.5px 0 #F0B44C, 0 8px 20px rgba(218, 156, 52, 0.18);
  }}
  /* 3. 已付消费 (已付消费中) - Smoked Crimson Lacquer (RED) */
  .k63-tbl-paid {{
    background: linear-gradient(160deg, rgba(224, 42, 74, 0.34) 0%, rgba(24, 10, 15, 0.97) 74%);
    border: 0.5px solid rgba(255, 92, 122, 0.58);
    box-shadow: inset 0 2.5px 0 #FF4D6D, 0 8px 22px rgba(210, 36, 68, 0.24);
  }}
  /* 4. 后结 (未结挂账) - Glacier Steel Blue (BLUE) */
  .k63-tbl-postpay {{
    background: linear-gradient(165deg, rgba(48, 118, 245, 0.26) 0%, rgba(12, 18, 32, 0.97) 72%);
    border: 0.5px solid rgba(102, 162, 255, 0.45);
    box-shadow: inset 0 2.5px 0 #5C9BFF, 0 8px 20px rgba(32, 92, 220, 0.16);
  }}
  /* 5. 预订 - Twilight Amethyst Pinstripe + Left Bar (PURPLE) */
  .k63-tbl-res {{
    background:
      repeating-linear-gradient(-45deg, rgba(176, 136, 255, 0.08) 0 4px, transparent 4px 10px),
      linear-gradient(165deg, rgba(130, 82, 238, 0.24) 0%, rgba(16, 12, 28, 0.97) 75%);
    border: 0.5px solid rgba(176, 136, 255, 0.45);
    box-shadow: inset 3.5px 0 0 #B088FF, 0 8px 20px rgba(118, 68, 224, 0.14);
  }}
  /* 6. 待清台 - Pure Frost Platinum Dashed Frame */
  .k63-tbl-clear {{
    background: linear-gradient(165deg, rgba(244, 246, 250, 0.065) 0%, rgba(13, 14, 19, 0.94) 80%);
    border: 1px dashed rgba(244, 246, 250, 0.58);
    box-shadow: inset 0 0 18px rgba(244, 246, 250, 0.035);
  }}
  .k63-tbl-amt {{
    font-size: 17.5px; line-height: 1.1; font-weight: 500; letter-spacing: -0.02em;
    background: linear-gradient(180deg, #FFFFFF 0%, #D4DBE9 100%);
    -webkit-background-clip: text; -webkit-text-fill-color: transparent;
  }}
  .k63-tbl-tag {{
    font-size: 9px; line-height: 1.15; padding: 1.5px 4px; border-radius: 4px;
    background: rgba(255, 255, 255, 0.12); color: #F4F6FA; white-space: nowrap; flex-shrink: 0;
  }}

  /* Unified Bottom Split Card: Left = 存酒到期 (42%) | Tapered Silver Divider | Right = 营销业绩 (58%) */
  .k63-bottom-split {{
    position: relative; border-radius: 18px;
    display: grid; grid-template-columns: 42% 1px 1fr;
    background: radial-gradient(ellipse 52% 95% at 8% 20%, rgba(196, 37, 61, 0.16), transparent 72%),
                radial-gradient(ellipse 46% 90% at 92% 85%, rgba(244, 246, 250, 0.045), transparent 70%),
                linear-gradient(180deg, rgba(21, 21, 28, 0.84) 0%, rgba(12, 12, 17, 0.91) 100%);
    border: 0.5px solid rgba(255, 255, 255, 0.095);
    box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.095), 0 8px 22px rgba(0, 0, 0, 0.24);
    overflow: hidden;
  }}
  .k63-split-vsep {{
    width: 1px; margin: 12px 0;
    background: linear-gradient(180deg, rgba(255, 255, 255, 0.04) 0%, rgba(229, 232, 240, 0.28) 28%, rgba(229, 232, 240, 0.22) 72%, rgba(255, 255, 255, 0.04) 100%);
  }}
  .k63-split-left {{
    padding: 12px 12px 12px 13px; cursor: pointer; text-align: left; font-family: inherit;
    background: linear-gradient(155deg, rgba(196, 37, 61, 0.12) 0%, transparent 68%);
    display: flex; flex-direction: column; justify-content: space-between; min-width: 0;
  }}
  .k63-split-left-clear {{ background: transparent; }}
  .k63-split-right {{
    padding: 12px 13px 12px 12px; cursor: pointer; text-align: left; font-family: inherit;
    display: flex; flex-direction: column; justify-content: space-between; min-width: 0;
  }}
  .k63-split-head {{
    display: flex; align-items: center; justify-content: space-between; gap: 4px;
    font-size: 11.5px; line-height: 16px; height: 16px; font-weight: 500; color: #C2C9D9; margin-bottom: 8px;
  }}
  .k63-split-title {{ display: inline-flex; align-items: center; gap: 5px; white-space: nowrap; }}
  .k63-wake-big {{
    display: flex; align-items: baseline; gap: 4px; margin: 2px 0 4px;
  }}
  .k63-wake-num {{
    font-size: 30px; line-height: 1; font-weight: 500; letter-spacing: -0.03em;
    background: linear-gradient(180deg, #FFFFFF 0%, #F08A9B 100%);
    -webkit-background-clip: text; -webkit-text-fill-color: transparent;
  }}
  .k63-wake-unit {{ font-size: 11px; color: #B4BCCF; }}
  .k63-wake-sub {{ font-size: 10.5px; line-height: 16px; color: #9298AA; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }}
  .k63-wake-cta {{
    margin-top: 7px; display: inline-flex; align-items: center; gap: 3px;
    font-size: 10.5px; font-weight: 500; color: #F07D92;
  }}
  .k63-rank-list {{ display: flex; flex-direction: column; gap: 6px; }}
  .k63-rank-row {{
    display: flex; align-items: center; justify-content: space-between; gap: 6px; min-width: 0;
  }}
  .k63-rank-row-1 {{
    padding-bottom: 6px;
    border-bottom: 0.5px solid rgba(255, 255, 255, 0.075);
  }}
  .k63-rank-left {{ display: inline-flex; align-items: center; gap: 6px; min-width: 0; }}
  .k63-rank-badge-1 {{
    display: inline-flex; align-items: center; justify-content: center;
    padding: 1.5px 5px; border-radius: 999px; font-size: 9.5px; font-weight: 600;
    background: rgba(196, 37, 61, 0.2); border: 0.5px solid rgba(229, 104, 125, 0.45);
    color: #F08A9B; flex-shrink: 0;
  }}
  .k63-rank-badge-2 {{
    width: 17px; height: 17px; border-radius: 50%; flex-shrink: 0;
    display: inline-flex; align-items: center; justify-content: center;
    font-size: 10px; font-weight: 600;
    background: rgba(244, 246, 250, 0.13); border: 0.6px solid rgba(244, 246, 250, 0.45); color: #F4F6FA;
  }}
  .k63-rank-badge-3 {{
    width: 17px; height: 17px; border-radius: 50%; flex-shrink: 0;
    display: inline-flex; align-items: center; justify-content: center;
    font-size: 10px; font-weight: 600;
    background: rgba(207, 214, 230, 0.055); border: 0.6px solid rgba(154, 164, 186, 0.34); color: #A8B1C4;
  }}
  .k63-rank-name-1 {{ font-size: 13.5px; font-weight: 600; color: #FFFFFF; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }}
  .k63-rank-name {{ font-size: 12.5px; font-weight: 500; color: #D8DFEE; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }}
  .k63-rank-amt-1 {{ font-size: 15.5px; font-weight: 500; color: #FFFFFF; letter-spacing: -0.02em; flex-shrink: 0; }}
  .k63-rank-amt {{ font-size: 13.5px; font-weight: 500; color: #CFD6E6; letter-spacing: -0.015em; flex-shrink: 0; }}
  .phone-frame.dev-narrow .k63-split-left {{ padding: 10px 9px 10px 11px; }}
  .phone-frame.dev-narrow .k63-split-right {{ padding: 10px 11px 10px 9px; }}
  .phone-frame.dev-narrow .k63-wake-num {{ font-size: 24px; }}
  .phone-frame.dev-narrow .k63-rank-name-1 {{ font-size: 12.5px; }}
  .phone-frame.dev-narrow .k63-rank-amt-1 {{ font-size: 14px; }}
  .phone-frame.dev-narrow .k63-rank-name {{ font-size: 12px; }}
  .phone-frame.dev-narrow .k63-rank-amt {{ font-size: 12.5px; }}
  /* Luxury Team Ranking Sheet (NO.1 Hero Spotlight + Unified 2~8+ List) */
  .k63-tm-sheet {{
    max-height: 84%; display: flex; flex-direction: column;
    background: radial-gradient(ellipse 75% 40% at 18% 0%, rgba(196, 37, 61, 0.18), transparent 68%),
                linear-gradient(180deg, #13131B 0%, #0B0B10 100%);
    border-top: 0.5px solid rgba(255, 255, 255, 0.13);
    box-shadow: 0 -20px 50px rgba(0, 0, 0, 0.72);
  }}
  .k63-tm-handle {{ width: 34px; height: 3.5px; border-radius: 999px; background: rgba(255, 255, 255, 0.18); margin: 0 auto 12px; }}
  .k63-tm-summary {{
    display: grid; grid-template-columns: repeat(3, 1fr);
    border-radius: 14px; background: rgba(255, 255, 255, 0.035);
    border: 0.5px solid rgba(255, 255, 255, 0.08);
    padding: 9px 10px; margin-top: 12px; flex-shrink: 0;
  }}
  .k63-tm-sum-cell {{ display: flex; flex-direction: column; align-items: center; gap: 2px; }}
  .k63-tm-sum-sep {{ border-left: 0.5px solid rgba(255, 255, 255, 0.08); }}
  .k63-tm-sum-k {{ font-size: 10px; color: #8A91A4; }}
  .k63-tm-sum-v {{ font-size: 14.5px; font-weight: 500; color: #F4F6FA; letter-spacing: -0.015em; }}
  .k63-tm-champ {{
    position: relative; border-radius: 18px; padding: 13px 14px 12px;
    background: radial-gradient(ellipse 68% 120% at 0% 0%, rgba(196, 37, 61, 0.22), transparent 68%),
                linear-gradient(180deg, rgba(28, 24, 34, 0.94) 0%, rgba(16, 15, 22, 0.98) 100%);
    border: 0.5px solid rgba(229, 104, 125, 0.36);
    box-shadow: inset 0 0.5px 0 rgba(255, 190, 200, 0.22), 0 8px 20px rgba(0, 0, 0, 0.3);
    margin-bottom: 10px;
  }}
  .k63-tm-champ-amt {{
    font-size: 23px; line-height: 1.05; font-weight: 500; letter-spacing: -0.025em;
    background: linear-gradient(180deg, #FFFFFF 0%, #D8E0EE 100%);
    -webkit-background-clip: text; -webkit-text-fill-color: transparent;
  }}
  .k63-tm-champ-bar {{ height: 3px; border-radius: 99px; background: rgba(255, 255, 255, 0.08); overflow: hidden; margin-top: 11px; }}
  .k63-tm-body {{ flex: 1; overflow-y: auto; margin-top: 12px; }}
  .k63-tm-list {{
    border-radius: 18px; overflow: hidden;
    background: linear-gradient(180deg, rgba(21, 21, 29, 0.88) 0%, rgba(13, 13, 19, 0.96) 100%);
    border: 0.5px solid rgba(255, 255, 255, 0.085);
  }}
  .k63-tm-row {{
    display: flex; align-items: center; justify-content: space-between; gap: 10px;
    padding: 10.5px 13px; border-bottom: 0.5px solid rgba(255, 255, 255, 0.06);
  }}
  .k63-tm-row:last-child {{ border-bottom: none; }}
  .k63-tm-rank-idx {{
    width: 22px; height: 22px; border-radius: 50%; flex-shrink: 0;
    display: inline-flex; align-items: center; justify-content: center;
    font-size: 11px; font-weight: 600; color: #7C8397;
  }}
  .k63-tm-rank-2 {{ background: rgba(244, 246, 250, 0.13); border: 0.7px solid rgba(244, 246, 250, 0.45); color: #F4F6FA; }}
  .k63-tm-rank-3 {{ background: rgba(207, 214, 230, 0.06); border: 0.6px solid rgba(154, 164, 186, 0.35); color: #B4BCCF; }}
  .k63-tm-bar-bg {{ height: 2px; border-radius: 99px; background: rgba(255, 255, 255, 0.06); overflow: hidden; margin-top: 5px; }}
  .k63-tm-bar-2 {{ height: 100%; border-radius: 99px; background: linear-gradient(90deg, rgba(229, 232, 240, 0.35), rgba(244, 246, 250, 0.85)); }}
  .k63-tm-bar-n {{ height: 100%; border-radius: 99px; background: rgba(168, 177, 196, 0.42); }}
  .k63-tm-live-pill {{
    display: inline-flex; align-items: center; gap: 4px;
    padding: 1.5px 6px; border-radius: 999px; font-size: 9.5px; line-height: 1.2;
    background: rgba(92, 155, 255, 0.14); border: 0.5px solid rgba(102, 162, 255, 0.42);
    color: #9CC2FF; white-space: nowrap; flex-shrink: 0;
  }}
  .k63-tm-live-dot {{ width: 4.5px; height: 4.5px; border-radius: 50%; background: #66A2FF; box-shadow: 0 0 6px rgba(102, 162, 255, 0.85); }}
  .k63-tm-sec-hd {{
    display: flex; align-items: center; justify-content: space-between;
    font-size: 11px; color: #8E95A8; margin: 12px 2px 7px;
  }}
  .k63-tm-bill-card {{
    border-radius: 15px; padding: 11px 13px; margin-bottom: 8px;
    background: linear-gradient(180deg, rgba(22, 22, 30, 0.9) 0%, rgba(13, 13, 19, 0.96) 100%);
    border: 0.5px solid rgba(255, 255, 255, 0.08);
  }}
  .k63-tm-book-pill {{
    display: inline-flex; align-items: center; gap: 3px;
    padding: 1.5px 6px; border-radius: 999px; font-size: 9.5px; line-height: 1.25;
    background: rgba(176, 136, 255, 0.14); border: 0.5px solid rgba(176, 136, 255, 0.38);
    color: #D7C2FF; white-space: nowrap; flex-shrink: 0;
  }}
  .k63-tm-seat-row {{
    display: flex; align-items: center; gap: 6px; overflow-x: auto;
    padding-bottom: 9px; margin-bottom: 8px;
    border-bottom: 0.5px solid rgba(255, 255, 255, 0.08);
  }}
  .k63-tm-seat-chip {{
    display: inline-flex; align-items: center; gap: 4px;
    padding: 4.5px 10.5px; border-radius: 999px; cursor: pointer; font-family: inherit;
    background: rgba(255, 255, 255, 0.055); border: 0.5px solid rgba(255, 255, 255, 0.12);
    color: #B4BCCF; font-size: 11.5px; font-weight: 500; white-space: nowrap; flex-shrink: 0;
    transition: all 0.14s ease;
  }}
  .k63-tm-seat-chip-on {{
    background: #F4F6FA; border-color: #F4F6FA; color: #060609; font-weight: 600;
  }}
  .k63-tm-seat-chip-topup {{
    border-color: rgba(238, 149, 96, 0.42); color: #F7B586; background: rgba(238, 149, 96, 0.12);
  }}
  .k63-tm-seat-chip-topup.k63-tm-seat-chip-on {{
    background: #F7B586; border-color: #F7B586; color: #060609;
  }}
  .k63-tm-seat-chip-muted {{
    border-style: dashed; border-color: rgba(255, 255, 255, 0.16); color: #7D8498;
  }}
  .k63-tm-seat-chip-muted.k63-tm-seat-chip-on {{
    background: rgba(207, 214, 230, 0.2); border-style: solid; border-color: rgba(207, 214, 230, 0.5); color: #F4F6FA;
  }}
  .k63-tm-det-meta {{
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    font-size: 10.5px; color: #8E95A8; margin-bottom: 6px;
  }}
  .k63-tm-det-list {{ max-height: 235px; overflow-y: auto; }}
  .k63-tm-det-item {{
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    padding: 5px 0; border-bottom: 0.5px solid rgba(255, 255, 255, 0.045);
    font-size: 11.5px;
  }}
  .k63-tm-det-item:last-child {{ border-bottom: none; }}
  .k63-tm-det-foot {{
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    margin-top: 7px; padding-top: 7px;
    border-top: 0.5px solid rgba(255, 255, 255, 0.08);
    font-size: 11px;
  }}
  .k63-tm-acc-box {{
    margin-top: 10px; padding: 10px 11px; border-radius: 13px;
    background: rgba(6, 6, 10, 0.62); border: 0.5px solid rgba(255, 255, 255, 0.085);
    animation: k63DropIn 0.18s cubic-bezier(0.22, 1, 0.36, 1) both;
  }}
  @keyframes k63DropIn {{
    from {{ opacity: 0; transform: translateY(-5px); }}
    to {{ opacity: 1; transform: translateY(0); }}
  }}
  .k63-tm-acc-book {{
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    padding-bottom: 7px; margin-bottom: 6px;
    border-bottom: 0.5px solid rgba(255, 255, 255, 0.07);
    font-size: 11px; color: #CBB2FF;
  }}
  .k63-tm-acc-line {{
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    padding: 7px 2px; border-bottom: 0.5px solid rgba(255, 255, 255, 0.045);
    font-size: 11.5px; cursor: pointer;
  }}
  .k63-tm-acc-line:last-child {{ border-bottom: none; padding-bottom: 1px; }}
  .k63-tm-chev-btn {{
    width: 24px; height: 24px; border-radius: 50%; flex-shrink: 0; margin-left: 8px;
    display: inline-flex; align-items: center; justify-content: center;
    background: rgba(255, 255, 255, 0.06); border: 0.5px solid rgba(255, 255, 255, 0.12);
    transition: background 0.16s ease, border-color 0.16s ease;
  }}
  .k63-tm-chev-btn-open {{
    background: rgba(229, 232, 240, 0.14); border-color: rgba(229, 232, 240, 0.34);
  }}
  .k63-tm-chev-ico {{
    width: 6px; height: 6px;
    border-right: 1.5px solid #B8C0D2; border-bottom: 1.5px solid #B8C0D2;
    transform: translateY(-1.5px) rotate(45deg);
    transition: transform 0.2s cubic-bezier(0.22, 1, 0.36, 1), border-color 0.16s ease;
  }}
  .k63-tm-chev-btn-open .k63-tm-chev-ico {{
    border-color: #FFFFFF;
    transform: translateY(1.5px) rotate(225deg);
  }}
  .k63-tm-body-wrap {{ position: relative; flex: 1; min-height: 0; display: flex; flex-direction: column; }}
  .k63-tm-scroll-fade {{
    position: absolute; left: 0; right: 0; bottom: 0; height: 20px; pointer-events: none;
    background: linear-gradient(180deg, transparent 0%, rgba(11, 11, 16, 0.92) 100%);
  }}
  .k63-tm-live-strip {{
    display: flex; align-items: center; gap: 7px; margin-top: 11px; flex-shrink: 0;
    overflow-x: auto; padding-bottom: 2px;
  }}
  .k63-tm-live-lbl {{ font-size: 10.5px; color: #7D8498; white-space: nowrap; flex-shrink: 0; }}
  .k63-tm-live-chip {{
    display: inline-flex; align-items: center; gap: 5px;
    padding: 5px 10px; border-radius: 999px; cursor: pointer; font-family: inherit;
    background: rgba(56, 126, 248, 0.14); border: 0.5px solid rgba(102, 162, 255, 0.42);
    color: #EBF2FF; font-size: 11.5px; white-space: nowrap; flex-shrink: 0;
  }}
  .k63-tm-hero-bar {{
    display: flex; align-items: flex-end; justify-content: space-between; gap: 12px;
    margin-top: 12px; padding-bottom: 11px;
    border-bottom: 0.5px solid rgba(255, 255, 255, 0.08); flex-shrink: 0;
  }}
  .k63-tm-hero-main {{
    font-size: 28px; line-height: 1.0; font-weight: 500; letter-spacing: -0.025em; margin-top: 4px;
    background: linear-gradient(180deg, #FFFFFF 0%, #D8E0EE 100%);
    -webkit-background-clip: text; -webkit-text-fill-color: transparent;
  }}
  .k63-tm-hero-sub {{
    font-size: 19px; line-height: 1.0; font-weight: 500; letter-spacing: -0.02em; margin-top: 4px; color: #CFD6E6;
  }}
  .k63-tm-ledger {{
    border-radius: 16px; overflow: hidden;
    background: linear-gradient(180deg, rgba(21, 21, 29, 0.88) 0%, rgba(13, 13, 19, 0.96) 100%);
    border: 0.5px solid rgba(255, 255, 255, 0.08);
  }}
  .k63-tm-lrow {{
    padding: 11px 13px; border-bottom: 0.5px solid rgba(255, 255, 255, 0.06); cursor: pointer;
  }}
  .k63-tm-lrow:last-child {{ border-bottom: none; }}
  .k63-tm-lrow-muted {{ opacity: 0.55; }}
  .k63-tm-caret {{
    display: inline-block; font-size: 12px; color: #8E95A8;
    transition: transform 0.16s ease; margin-left: 6px;
  }}
  .k63-tm-caret-open {{ transform: rotate(180deg); color: #F4F6FA; }}
  .k63-tm-bill-expand {{
    margin-top: 9px; padding: 9px 10px; border-radius: 11px;
    background: rgba(255, 255, 255, 0.03);
    display: flex; flex-direction: column; gap: 6px;
  }}
  .k63-tm-item-row {{
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    font-size: 11.5px; color: #D6DDEA;
  }}
  .k63-tm-tbl-card {{
    border-radius: 15px; padding: 10px 13px; margin-bottom: 7px; cursor: pointer;
    background: linear-gradient(155deg, rgba(48, 118, 245, 0.16) 0%, rgba(13, 16, 26, 0.95) 75%);
    border: 0.5px solid rgba(102, 162, 255, 0.36);
    display: flex; align-items: center; justify-content: space-between; gap: 10px;
  }}
  .k63-tm-tag {{
    display: inline-flex; align-items: center; padding: 1.5px 5.5px; border-radius: 5px;
    font-size: 9.5px; line-height: 1.2; background: rgba(255, 255, 255, 0.06);
    color: #B4BCCF; border: 0.5px solid rgba(255, 255, 255, 0.09);
  }}
  .k63-tm-tag-red {{ background: rgba(196, 37, 61, 0.16); color: #F08A9B; border-color: rgba(229, 104, 125, 0.35); }}
  .k63-tm-tag-qr {{ background: rgba(244, 246, 250, 0.1); color: #F4F6FA; border-color: rgba(244, 246, 250, 0.25); }}
  .k63-tm-tag-topup {{ background: rgba(238, 149, 96, 0.16); color: #F7B586; border-color: rgba(238, 149, 96, 0.42); }}
  .k63-tm-tag-muted {{ background: rgba(255, 255, 255, 0.04); color: #7C8397; border-color: rgba(255, 255, 255, 0.08); }}
  .k63-tm-bill-muted {{ opacity: 0.68; border-style: dashed; border-color: rgba(255, 255, 255, 0.12); }}
  .k63-team-card {{
    position: relative; border-radius: 18px;
    background: radial-gradient(ellipse 46% 120% at 10% 24%, rgba(196, 37, 61, 0.13), transparent 72%),
                linear-gradient(180deg, rgba(21, 21, 28, 0.84) 0%, rgba(12, 12, 17, 0.90) 100%);
    border: 0.5px solid var(--k63-border-hair);
    box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.085);
    padding: 11.5px 14px 11px; cursor: pointer; overflow: hidden;
  }}
  .k63-team-head {{
    display: flex; align-items: center; justify-content: space-between;
    font-size: 13px; font-weight: 500; color: #C2C9D9; margin-bottom: 8px;
  }}
  .k63-team-row {{ display: flex; align-items: center; justify-content: space-between; gap: 10px; }}
  .k63-team-left {{ display: flex; align-items: center; gap: 9px; min-width: 0; flex: 1; }}
  .k63-medallions {{ display: flex; align-items: center; flex-shrink: 0; }}
  .k63-av {{ position: relative; border-radius: 50%; display: flex; align-items: center; justify-content: center; font-weight: 500; flex-shrink: 0; }}
  .k63-av-1 {{
    width: 30px; height: 30px; font-size: 12px; color: var(--k63-platinum);
    background: linear-gradient(145deg, #2D2D3B 0%, #14141D 100%);
    border: 1px solid rgba(229, 104, 125, 0.58);
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.22), 0 0 13px rgba(196, 37, 61, 0.28); z-index: 4;
  }}
  .k63-av-1-dot {{ position: absolute; top: -1px; right: -1px; width: 5.5px; height: 5.5px; border-radius: 50%; background: var(--k63-crimson); border: 1.2px solid #0E0E14; }}
  .k63-av-2 {{ width: 25px; height: 25px; margin-left: -8px; font-size: 10px; color: var(--k63-silver); background: linear-gradient(145deg, #1E1E28 0%, #111118 100%); border: 1px solid rgba(255, 255, 255, 0.16); z-index: 3; }}
  .k63-av-3 {{ width: 23px; height: 23px; margin-left: -8px; font-size: 9.5px; color: var(--k63-muted); background: #111117; border: 1px solid rgba(255, 255, 255, 0.1); z-index: 2; }}
  .k63-lead-pill {{ font-size: 9px; line-height: 1; padding: 2px 5.5px; border-radius: 99px; background: rgba(196, 37, 61, 0.16); border: 0.5px solid rgba(229, 104, 125, 0.36); color: var(--k63-crimson-soft); }}
  .k63-lead-amt {{ font-size: 22px; line-height: 1; font-weight: 500; letter-spacing: -0.025em; background: linear-gradient(180deg, #FFFFFF 0%, #D4DBE9 100%); -webkit-background-clip: text; -webkit-text-fill-color: transparent; }}
  .k63-ratio-rail {{ margin-top: 8.5px; height: 2px; display: flex; align-items: center; gap: 2.5px; }}
  .k63-ratio-s1 {{ height: 100%; border-radius: 99px; background: linear-gradient(90deg, rgba(229, 232, 240, 0.42) 0%, rgba(244, 246, 250, 0.92) 82%, #E5687D 100%); transition: width 0.55s cubic-bezier(0.22, 1, 0.36, 1); }}
  .k63-ratio-s2 {{ height: 100%; border-radius: 99px; background: rgba(207, 214, 230, 0.34); transition: width 0.55s cubic-bezier(0.22, 1, 0.36, 1); }}
  .k63-ratio-s3 {{ height: 100%; border-radius: 99px; background: rgba(255, 255, 255, 0.13); transition: width 0.55s cubic-bezier(0.22, 1, 0.36, 1); }}
  .k63-podium-divider {{
    margin: 9px 0 8.5px; height: 1px; width: 100%;
    background: linear-gradient(90deg, rgba(255, 255, 255, 0.03) 0%, rgba(229, 232, 240, 0.24) 22%, rgba(244, 246, 250, 0.16) 72%, rgba(255, 255, 255, 0.03) 100%);
  }}
  .k63-podium-sub {{ display: grid; grid-template-columns: repeat(2, 1fr); gap: 12px; }}
  .k63-tp-cell {{ display: flex; align-items: center; justify-content: space-between; gap: 6px; min-width: 0; }}
  .k63-tp-sep {{ padding-left: 12px; border-left: 0.5px solid var(--k63-border-hair); }}
  .k63-medal-1 {{
    display: inline-flex; align-items: center; justify-content: center;
    padding: 2px 7px; border-radius: 999px; font-size: 10.5px; font-weight: 600; letter-spacing: 0.03em;
    background: rgba(196, 37, 61, 0.16);
    color: #F08A9B; border: 0.5px solid rgba(229, 104, 125, 0.42);
  }}
  .k63-lead-name {{ font-size: 15.5px; font-weight: 600; color: #FFFFFF; line-height: 1.1; }}
  .k63-lead-meta {{ font-size: 11px; color: #8E95A8; margin-top: 3px; }}
  .k63-medal-num {{
    width: 20px; height: 20px; border-radius: 50%; flex-shrink: 0;
    display: inline-flex; align-items: center; justify-content: center;
    font-size: 11.5px; font-weight: 600; margin-right: 7px;
  }}
  .k63-medal-2 {{
    background: rgba(244, 246, 250, 0.13);
    border: 0.7px solid rgba(244, 246, 250, 0.48); color: #F4F6FA;
  }}
  .k63-medal-3 {{
    background: rgba(207, 214, 230, 0.055);
    border: 0.6px solid rgba(154, 164, 186, 0.34); color: #A8B1C4;
  }}
  .k63-runner-wrap {{ display: inline-flex; align-items: center; min-width: 0; }}
  .k63-runner-name {{ font-size: 14px; color: #E8EDF7; white-space: nowrap; font-weight: 500; }}
  .k63-runner-amt {{ font-size: 16px; font-weight: 500; color: #FFFFFF; letter-spacing: -0.015em; flex-shrink: 0; }}
  /* Extra offline-safe Tailwind utilities used by 6.3 modals/views */
  .text-\\[\\#F4F6FA\\] {{ color: #F4F6FA; }}
  .text-\\[\\#D2D8E8\\] {{ color: #D2D8E8; }}
  .text-\\[\\#9298AA\\] {{ color: #9298AA; }}
  .text-\\[\\#63697B\\] {{ color: #63697B; }}
  .text-\\[\\#E5687D\\] {{ color: #E5687D; }}
  .text-\\[11\\.5px\\] {{ font-size: 11.5px; }}
  .text-\\[12\\.5px\\] {{ font-size: 12.5px; }}
  .text-\\[13px\\] {{ font-size: 13px; }}
  .text-\\[10\\.5px\\] {{ font-size: 10.5px; }}
  .text-\\[9\\.5px\\] {{ font-size: 9.5px; }}
  .h-\\[2\\.5px\\] {{ height: 2.5px; }}
  .bg-white\\/\\[0\\.025\\] {{ background-color: rgba(255,255,255,0.025); }}
  .bg-white\\/\\[0\\.035\\] {{ background-color: rgba(255,255,255,0.035); }}
  .border-y {{ border-top-width: 1px; border-bottom-width: 1px; }}
  .divide-y > :not([hidden]) ~ :not([hidden]) {{ border-top-width: 1px; border-top-style: solid; }}
  .divide-white\\/\\[0\\.07\\] > :not([hidden]) ~ :not([hidden]) {{ border-color: rgba(255,255,255,0.07); }}
"""

V65_LOGIN_AND_SHOP_CSS = """
  /* ==================== 6.3 极致暗场登录页 · 静谧 3D 标志 + 唯一经典刀锋扫光共鸣 (.k63-lg-*) ==================== */
  .k63-lg-wrap {
    position: relative; flex: 1; display: flex; flex-direction: column;
    justify-content: space-between;
    padding: 18px 22px 62px; overflow: hidden;
    background:
      radial-gradient(118% 52% at 50% -10%, rgba(196, 37, 61, 0.28) 0%, rgba(135, 18, 40, 0.09) 38%, rgba(6, 6, 9, 0) 72%),
      radial-gradient(66% 32% at 50% 34%, rgba(229, 232, 240, 0.055) 0%, rgba(6, 6, 9, 0) 70%),
      radial-gradient(88% 28% at 50% 108%, rgba(196, 37, 61, 0.13) 0%, rgba(6, 6, 9, 0) 64%),
      #060609;
  }
  .k63-lg-canvas {
    position: absolute; inset: 0; width: 100%; height: 100%;
    display: block; pointer-events: none; z-index: 5;
  }
  .k63-lg-canvas-back {
    z-index: 1;
  }
  .k63-lg-canvas-front {
    z-index: 5;
  }
  .k63-lg-top-meta {
    position: relative; z-index: 3; padding-top: 8px;
    padding-right: var(--cap-right, 108px);
    display: flex; align-items: center; gap: 7px; flex-shrink: 0;
  }
  .k63-lg-kdot {
    width: 5px; height: 5px; border-radius: 999px; background: #E53955;
    box-shadow: 0 0 8px rgba(229, 57, 85, 0.85);
  }
  .k63-lg-top-txt {
    font-size: 10.5px; letter-spacing: 0.14em; color: #9DA4B8; font-weight: 500;
  }
  @keyframes k63LgEnterUp {
    0% { opacity: 0; transform: translateY(14px); }
    100% { opacity: 1; transform: translateY(0); }
  }
  @keyframes k63LgLogoReveal {
    0% { opacity: 0; transform: scale(0.95); }
    100% { opacity: 1; transform: scale(1); }
  }
  @keyframes k63SpinRing {
    0% { transform: rotate(0deg); }
    100% { transform: rotate(360deg); }
  }
  /* 品牌 3D 陀螺仪主舞台（1Kb + 每一杯·都算数 真正融入 3D 透视景深空间） */
  .k63-lg-stage {
    position: relative; z-index: 3; flex: 1;
    display: flex; flex-direction: column; align-items: center; justify-content: center;
    padding: 14px 0 4px; min-height: 210px;
    perspective: 820px;
    animation: k63LgLogoReveal 0.55s cubic-bezier(0.22, 1, 0.36, 1) both;
  }
  .k63-lg-stage-3d {
    position: relative; display: flex; flex-direction: column; align-items: center; justify-content: center;
    transform-style: preserve-3d;
    will-change: transform;
  }
  .k63-lg-emblem-wrap {
    position: relative; width: 248px; height: 120px;
    display: flex; align-items: center; justify-content: center;
    transform-style: preserve-3d;
    will-change: transform;
  }
  .k63-lg-emblem-aura {
    position: absolute; inset: -18px -24px; pointer-events: none; z-index: 0;
    background:
      radial-gradient(46% 52% at 68% 54%, rgba(229, 57, 85, 0.24) 0%, rgba(196, 37, 61, 0.08) 48%, rgba(6, 6, 9, 0) 76%),
      radial-gradient(64% 58% at 42% 46%, rgba(229, 232, 240, 0.09) 0%, rgba(6, 6, 9, 0) 72%);
    transform: translateZ(-26px);
    will-change: transform;
  }
  .k63-lg-logo-img {
    position: relative; z-index: 2; width: 238px; height: 115px; display: block;
    filter: drop-shadow(0 18px 34px rgba(0, 0, 0, 0.88));
    will-change: filter, transform;
  }
  .k63-lg-slogan {
    position: relative; z-index: 3; margin-top: 10px;
    display: inline-flex; align-items: center; justify-content: center; gap: 11px;
    transform-style: preserve-3d;
    will-change: transform;
  }
  .k63-lg-slogan-wing {
    width: 28px; height: 0.75px; flex-shrink: 0;
    background: linear-gradient(90deg, rgba(229, 232, 240, 0) 0%, rgba(229, 232, 240, 0.42) 100%);
  }
  .k63-lg-slogan-wing-r {
    background: linear-gradient(270deg, rgba(229, 232, 240, 0) 0%, rgba(229, 232, 240, 0.42) 100%);
  }
  .k63-lg-slogan-txt {
    font-size: 13.5px; font-weight: 400; letter-spacing: 0.34em; padding-left: 0.34em;
    background: linear-gradient(180deg, #FFFFFF 0%, #D5DCEB 74%, #959EB4 100%);
    -webkit-background-clip: text; -webkit-text-fill-color: transparent;
    text-shadow: 0 4px 18px rgba(0, 0, 0, 0.65);
  }
  .k63-lg-slogan-dot {
    width: 3.5px; height: 3.5px; border-radius: 999px; flex-shrink: 0;
    background: #E53955;
    box-shadow: 0 0 8px rgba(229, 57, 85, 0.85);
  }
  /* 无边框建筑感通透融合登录舱（彻底去“盒子割裂感”，让登录控件直接悬浮于 3D 反重力黑曜石星场之中） */
  .k63-lg-lower {
    position: relative; z-index: 6; flex-shrink: 0;
    padding: 0 2px 4px;
    display: flex; flex-direction: column;
    animation: k63LgEnterUp 0.52s 0.06s cubic-bezier(0.22, 1, 0.36, 1) both;
  }
  .k63-lg-horizon {
    position: relative; width: 100%; height: 1px; margin-bottom: 16px;
    background: linear-gradient(90deg, rgba(229, 232, 240, 0) 0%, rgba(229, 232, 240, 0.14) 24%, rgba(255, 255, 255, 0.28) 50%, rgba(229, 232, 240, 0.14) 76%, rgba(229, 232, 240, 0) 100%);
    overflow: visible;
  }
  .k63-lg-horizon-glint {
    position: absolute; top: -0.5px; left: 50%; width: 76px; height: 2px; margin-left: -38px;
    border-radius: 999px;
    background: linear-gradient(90deg, rgba(229, 57, 85, 0) 0%, rgba(244, 246, 250, 0.72) 45%, rgba(229, 57, 85, 0.75) 58%, rgba(229, 57, 85, 0) 100%);
    will-change: transform;
  }
  .k63-lg-card {
    position: relative; padding: 0 2px;
    background: transparent; border: none; box-shadow: none;
  }
  .k63-lg-mode-bar {
    display: flex; align-items: center; justify-content: center; gap: 34px;
    margin-bottom: 20px;
  }
  .k63-lg-mode-btn {
    position: relative; padding: 4px 2px 9px; font-size: 13px; font-weight: 400;
    letter-spacing: 0.06em; color: #6E758A; background: transparent;
    transition: color 0.2s;
  }
  .k63-lg-mode-on {
    color: #F4F6FA; font-weight: 500;
  }
  .k63-lg-mode-on::after {
    content: ''; position: absolute; left: 50%; bottom: 0;
    width: 24px; height: 2px; margin-left: -12px; border-radius: 999px;
    background: linear-gradient(90deg, #E5E8F0 0%, #E53955 100%);
    box-shadow: 0 0 10px rgba(229, 57, 85, 0.55);
  }
  .k63-lg-field {
    display: flex; align-items: center; gap: 12px; height: 50px; padding: 0 16px;
    border-radius: 15px;
    background: rgba(255, 255, 255, 0.036);
    backdrop-filter: blur(16px); -webkit-backdrop-filter: blur(16px);
    border: 0.5px solid rgba(229, 232, 240, 0.11);
    box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.085);
    margin-bottom: 11px;
    transition: border-color 0.22s, background 0.22s, box-shadow 0.22s;
  }
  .k63-lg-field:focus-within {
    background: rgba(255, 255, 255, 0.058);
    border-color: rgba(235, 240, 250, 0.42);
    box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.16), 0 0 0 3px rgba(229, 232, 240, 0.045);
  }
  .k63-lg-flbl {
    font-size: 12px; font-weight: 400; color: #7C8398; letter-spacing: 0.06em;
    flex-shrink: 0; width: 28px;
  }
  .k63-lg-fsep {
    width: 0.5px; height: 14px; background: rgba(255, 255, 255, 0.12); flex-shrink: 0;
  }
  .k63-lg-input {
    flex: 1; min-width: 0; background: transparent; border: none; outline: none;
    font-size: 15.5px; color: #F4F6FA; letter-spacing: 0.02em;
  }
  .k63-lg-input::placeholder { color: #545A6C; }
  .k63-lg-pill-mini {
    font-size: 10.5px; color: #787F95; letter-spacing: 0.03em; flex-shrink: 0;
  }
  .k63-lg-eye {
    font-size: 11.5px; color: #8D95AA; padding: 4px 2px; flex-shrink: 0; cursor: pointer;
  }
  .k63-lg-cta {
    width: 100%; height: 52px; margin-top: 10px; border-radius: 999px;
    background: linear-gradient(135deg, #D92F4A 0%, #A91932 54%, #760F21 100%);
    border: 0.6px solid rgba(255, 186, 198, 0.34);
    color: #FFFFFF; font-size: 14.5px; font-weight: 500; letter-spacing: 0.14em;
    padding-left: 0.14em;
    box-shadow: inset 0 0.8px 0 rgba(255, 226, 232, 0.38), 0 14px 34px rgba(196, 37, 61, 0.36);
    display: flex; align-items: center; justify-content: center; gap: 6px;
    transition: transform 0.18s, box-shadow 0.2s;
  }
  .k63-lg-cta:active { transform: scale(0.985); }
  .k63-lg-spinner {
    width: 15px; height: 15px; border-radius: 999px;
    border: 1.8px solid rgba(255, 255, 255, 0.25);
    border-top-color: #FFFFFF;
    animation: k63SpinRing 0.65s linear infinite;
  }
  .k63-lg-wx-btn {
    width: 100%; height: 52px; border-radius: 999px;
    background: linear-gradient(180deg, #ECEFF6 0%, #CFD6E6 100%);
    color: #060609; font-size: 14px; font-weight: 600; letter-spacing: 0.06em;
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.85), 0 12px 28px rgba(0, 0, 0, 0.44);
    display: flex; align-items: center; justify-content: center; gap: 8px;
  }
  .k63-lg-wx-sep {
    display: flex; align-items: center; gap: 10px; margin: 14px 0;
  }
  .k63-lg-wx-line {
    flex: 1; height: 0.5px; background: rgba(255, 255, 255, 0.09);
  }
  .k63-lg-wx-sep-txt {
    font-size: 10.5px; color: #6B7287; letter-spacing: 0.04em;
  }
  .k63-lg-scan-card {
    width: 100%; padding: 14px 16px; border-radius: 15px; text-align: left;
    background: rgba(255, 255, 255, 0.036);
    backdrop-filter: blur(16px); -webkit-backdrop-filter: blur(16px);
    border: 0.5px solid rgba(229, 232, 240, 0.12);
    display: flex; align-items: center; justify-content: space-between; gap: 10px;
  }
  .k63-lg-foot {
    position: relative; z-index: 3; padding-top: 2px;
    display: flex; flex-direction: column; align-items: center; gap: 7px;
  }
  .k63-lg-pillars {
    display: flex; align-items: center; justify-content: center; gap: 10px;
    font-size: 10px; color: #7C8397; letter-spacing: 0.06em;
  }
  .k63-lg-pdot { width: 2.5px; height: 2.5px; border-radius: 999px; background: rgba(229, 57, 85, 0.55); }
  .k63-lg-foot-note {
    font-size: 10px; color: #555B6C; letter-spacing: 0.08em;
  }
  .phone-frame.dev-compact .k63-lg-wrap { padding: 10px 18px 32px; }
  .phone-frame.dev-compact .k63-lg-stage { min-height: 168px; padding: 6px 0 2px; }
  .phone-frame.dev-compact .k63-lg-emblem-wrap { width: 196px; height: 95px; }
  .phone-frame.dev-compact .k63-lg-logo-img { width: 190px; height: 92px; }
  .phone-frame.dev-compact .k63-lg-slogan { margin-top: 7px; gap: 8px; }
  .phone-frame.dev-compact .k63-lg-slogan-wing { width: 20px; }
  .phone-frame.dev-compact .k63-lg-slogan-txt { font-size: 12px; }
  .phone-frame.dev-compact .k63-lg-lower { padding: 0 2px 6px; }
  .phone-frame.dev-compact .k63-lg-horizon { margin-bottom: 13px; }
  .phone-frame.dev-compact .k63-lg-mode-bar { margin-bottom: 14px; gap: 28px; }
  .phone-frame.dev-compact .k63-lg-field { height: 44px; margin-bottom: 9px; }
  .phone-frame.dev-compact .k63-lg-cta,
  .phone-frame.dev-compact .k63-lg-wx-btn { height: 45px; margin-top: 6px; }
  .phone-frame.dev-narrow .k63-lg-wrap { padding: 0 16px 14px; }
  .phone-frame.dev-narrow .k63-lg-pillars { gap: 7px; font-size: 9.5px; }

  /* ==================== 6.3 手机管店 4 件套 (.k63-sm-*) ==================== */
  .k63-sm-grid {
    display: grid; grid-template-columns: 1fr 1fr; gap: 8px;
  }
  .k63-sm-tile {
    position: relative; padding: 13px 12px; border-radius: 18px; text-align: left;
    background: linear-gradient(155deg, rgba(22, 22, 30, 0.96) 0%, rgba(12, 12, 17, 0.98) 100%);
    border: 0.6px solid rgba(229, 232, 240, 0.11);
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.055);
    display: flex; flex-direction: column; gap: 6px;
  }
  .k63-sm-tile-head {
    display: flex; align-items: center; justify-content: space-between;
  }
  .k63-sm-badge {
    width: 26px; height: 26px; border-radius: 9px;
    background: rgba(207, 214, 230, 0.075); border: 0.5px solid rgba(207, 214, 230, 0.16);
    display: flex; align-items: center; justify-content: center;
    font-size: 11px; font-weight: 600; color: #E5E8F0;
  }
  .k63-sm-badge-red {
    background: rgba(196, 37, 61, 0.16); border-color: rgba(229, 57, 85, 0.34); color: #FF8DA3;
  }
  .k63-sm-title { font-size: 13px; font-weight: 600; color: #F4F6FA; line-height: 1.2; }
  .k63-sm-sub { font-size: 10.5px; color: #8E95A8; line-height: 1.25; }
  .k63-sub-head {
    padding: 4px var(--cap-right, 110px) 10px 18px;
    min-height: calc(var(--cap-h, 28px) + 14px);
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    border-bottom: 0.5px solid rgba(255, 255, 255, 0.07);
    flex-shrink: 0;
  }
  .k63-sm-action-bar {
    padding: 10px 18px 8px; display: flex; align-items: center; justify-content: space-between; gap: 8px;
    flex-shrink: 0;
  }
  .k63-sm-chip-row {
    display: flex; align-items: center; gap: 6px; overflow-x: auto; flex: 1; min-width: 0;
  }
  .k63-sm-chip {
    padding: 5px 11px; border-radius: 999px; font-size: 11px; color: #8E95A8;
    background: rgba(255, 255, 255, 0.04); border: 0.5px solid rgba(255, 255, 255, 0.08);
    white-space: nowrap; flex-shrink: 0;
  }
  .k63-sm-chip-on {
    background: #E5E8F0; color: #060609; font-weight: 600; border-color: transparent;
  }
  .k63-sm-add-btn {
    padding: 6px 12px; border-radius: 999px; font-size: 11px; font-weight: 600; color: #FFFFFF;
    background: linear-gradient(135deg, #CF2B45 0%, #8E1327 100%);
    border: 0.5px solid rgba(255, 165, 182, 0.32);
    white-space: nowrap; flex-shrink: 0;
  }
  .k63-sm-card {
    padding: 13px 14px; border-radius: 18px;
    background: linear-gradient(180deg, rgba(19, 19, 26, 0.94) 0%, rgba(13, 13, 18, 0.98) 100%);
    border: 0.6px solid rgba(255, 255, 255, 0.085);
  }
  .k63-sm-card-off { opacity: 0.52; border-style: dashed; }
  .k63-sm-perm {
    padding: 2px 7px; border-radius: 999px; font-size: 9.5px;
    background: rgba(207, 214, 230, 0.075); border: 0.5px solid rgba(207, 214, 230, 0.14);
    color: #C2C8D8; white-space: nowrap;
  }
  .k63-sm-perm-amber {
    background: rgba(240, 180, 76, 0.12); border-color: rgba(240, 180, 76, 0.30); color: #F5C97B;
  }
  .k63-sm-perm-red {
    background: rgba(196, 37, 61, 0.15); border-color: rgba(229, 57, 85, 0.34); color: #FF94A8;
  }
  .k63-sm-soldout-btn {
    padding: 5px 11px; border-radius: 999px; font-size: 10.5px; font-weight: 500;
    white-space: nowrap; flex-shrink: 0;
  }
  .k63-sm-soldout-on {
    background: rgba(196, 37, 61, 0.18); border: 0.6px solid rgba(229, 57, 85, 0.45); color: #FF8DA3;
  }
  .k63-sm-soldout-off {
    background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(255, 255, 255, 0.12); color: #CFD6E6;
  }
  .k63-sm-tier-card {
    padding: 12px 13px; border-radius: 16px;
    background: linear-gradient(145deg, rgba(247, 181, 134, 0.08) 0%, rgba(16, 16, 22, 0.96) 65%);
    border: 0.6px solid rgba(247, 181, 134, 0.24);
  }
  .k63-sm-stepper {
    display: inline-flex; align-items: center; gap: 8px;
    padding: 3px 5px; border-radius: 999px;
    background: rgba(6, 6, 10, 0.72); border: 0.5px solid rgba(255, 255, 255, 0.10);
  }
  .k63-sm-step-btn {
    width: 26px; height: 26px; border-radius: 999px;
    background: rgba(255, 255, 255, 0.07); color: #E5E8F0; font-size: 14px;
    display: flex; align-items: center; justify-content: center;
  }
  .k63-sm-av {
    width: 34px; height: 34px; border-radius: 999px; flex-shrink: 0;
    background: linear-gradient(145deg, #22232F 0%, #12131B 100%);
    border: 0.6px solid rgba(207, 214, 230, 0.24);
    color: #EEF1F7; font-size: 12.5px; font-weight: 600;
    display: flex; align-items: center; justify-content: center;
  }
  .k63-sm-av-boss {
    background: linear-gradient(145deg, rgba(196, 37, 61, 0.30) 0%, #161118 100%);
    border-color: rgba(229, 57, 85, 0.55); color: #FFFFFF;
  }
  .k63-c-amber { color: #F5C97B; }
  .k63-c-peach { color: #F7B586; }
  .k63-c-rose { color: #FF8DA3; }
  .k63-c-muted { color: #7D8498; }
  .k63-sm-div-row {
    padding: 9px 0; border-bottom: 0.5px solid rgba(255, 255, 255, 0.065);
    display: flex; align-items: center; justify-content: space-between; font-size: 12px;
  }
  .k63-sm-div-row:first-child { padding-top: 2px; }
  .k63-sm-div-row:last-child { padding-bottom: 2px; border-bottom: none; }
  .k63-sm-tier-pill {
    font-size: 9.5px; padding: 2px 6px; border-radius: 6px;
    background: rgba(247, 181, 134, 0.14); color: #F7B586;
  }
"""
V611_OPENING_CSS = """
  /* ===== v0.6.11 Opening Must-Haves, Member Security & 2-Tap Guard ===== */
  .k63-sheet-box {
    background: #101016;
    border-top: 0.5px solid rgba(255, 255, 255, 0.12);
    border-top-left-radius: 28px;
    border-top-right-radius: 28px;
    max-height: 86%;
    overflow-y: auto;
  }
  .k63-modal-backdrop {
    background: rgba(0, 0, 0, 0.82);
    backdrop-filter: blur(6px);
    -webkit-backdrop-filter: blur(6px);
  }
  .k63-co-wine {
    background: linear-gradient(145deg, rgba(196, 37, 61, 0.15) 0%, rgba(16, 16, 22, 0.96) 68%);
    border: 0.5px solid rgba(196, 37, 61, 0.36);
    border-radius: 16px;
    padding: 12px 13px;
  }
  .k63-co-deal {
    background: rgba(6, 6, 10, 0.72);
    border: 0.5px solid rgba(255, 255, 255, 0.08);
    border-radius: 14px;
    padding: 10px 11px;
  }
  .k63-co-in {
    background: #08080C;
    border: 0.5px solid rgba(255, 255, 255, 0.12);
    border-radius: 10px;
    color: #F3F4F8;
    padding: 6px 10px;
    font-size: 12px;
  }
  .k63-co-in-lg {
    background: #08080C;
    border: 0.5px solid rgba(255, 255, 255, 0.12);
    border-radius: 12px;
    color: #F3F4F8;
    padding: 10px 13px;
    font-size: 14px;
  }
  .k63-co-pill {
    padding: 5px 10px;
    border-radius: 999px;
    font-size: 10.5px;
    line-height: 1.25;
    text-align: center;
  }
  .k63-co-busy {
    opacity: 0.52;
    pointer-events: none;
  }
  .k63-tap-armed {
    background: linear-gradient(135deg, #D92643 0%, #8C1327 100%);
    color: #FFFFFF;
    border: 0.5px solid rgba(255, 164, 180, 0.58);
    box-shadow: 0 6px 18px rgba(196, 37, 61, 0.36);
    font-weight: 600;
  }
  .k63-danger-soft {
    background: rgba(196, 37, 61, 0.15);
    color: #E5687D;
    border: 0.5px solid rgba(196, 37, 61, 0.36);
  }
  .k63-draft-pill {
    background: rgba(255, 255, 255, 0.055);
    border: 0.5px solid rgba(255, 255, 255, 0.11);
    border-radius: 14px;
    padding: 6px 12px;
  }
  .k63-pkg-grp {
    background: rgba(255, 255, 255, 0.028);
    border: 0.5px solid rgba(255, 255, 255, 0.08);
    border-radius: 16px;
    padding: 12px;
  }
  .k63-mb-box {
    background: #08080C;
    border: 0.5px solid rgba(255, 255, 255, 0.09);
    border-radius: 14px;
    padding: 10px 12px;
  }
  .k63-mb-tx-scroll {
    background: #08080C;
    border: 0.5px solid rgba(255, 255, 255, 0.08);
    border-radius: 12px;
    padding: 4px 12px;
    max-height: 138px;
    overflow-y: auto;
  }
  .k63-mb-frozen {
    background: rgba(196, 37, 61, 0.22);
    color: #FF8DA3;
    border: 0.5px solid rgba(196, 37, 61, 0.44);
    border-radius: 6px;
    padding: 1px 6px;
    font-size: 9.5px;
  }
  .k63-tag-pill {
    background: rgba(255, 255, 255, 0.08);
    color: #CFD6E6;
    border-radius: 5px;
    padding: 1px 6px;
    font-size: 9.5px;
  }
  .k63-txt-muted { color: #8E93A4; }
  .k63-txt-dim { color: #6A6E80; }
  .k63-txt-silver { color: #CFD6E6; }
  .k63-txt-bright { color: #F3F4F8; }
  .k63-txt-danger { color: #E5687D; }
  .k63-fs-10 { font-size: 10px; }
  .k63-fs-11 { font-size: 11px; }
  .k63-bdr-b { border-bottom: 0.5px solid rgba(255, 255, 255, 0.06); }
  .k63-bdr-t { border-top: 0.5px solid rgba(255, 255, 255, 0.07); }
  .k63-mt-3 { margin-top: 12px; }
  .k63-mt-6 { margin-top: 24px; }
  .k63-inv-ok-box {
    background: rgba(156, 231, 184, 0.08);
    border: 0.5px solid rgba(156, 231, 184, 0.3);
  }
  .k63-pay-grid4 {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 8px;
  }
  .k63-grid-5 {
    display: grid;
    grid-template-columns: repeat(5, minmax(0, 1fr));
    gap: 5px;
  }
  .k63-co-in-sm {
    background: #08080C;
    border: 0.5px solid rgba(255, 255, 255, 0.12);
    border-radius: 999px;
    color: #F3F4F8;
    padding: 5px 8px;
    font-size: 10.5px;
    width: 68px;
    text-align: center;
  }
  .k63-cat-rail {
    width: 78px;
    background: #0A0A0E;
    border-right: 0.5px solid rgba(255, 255, 255, 0.06);
  }
  .k63-cat-item {
    padding: 12px 4px;
    font-size: 12px;
    color: #6A6E80;
    text-align: center;
  }
  .k63-cat-item-on {
    padding: 12px 4px;
    font-size: 12px;
    color: #F3F4F8;
    font-weight: 600;
    background: rgba(255, 255, 255, 0.06);
    border-right: 2px solid #C4253D;
    text-align: center;
  }
"""
V63_STYLE_BLOCK = V63_STYLE_BLOCK + "\n" + V65_LOGIN_AND_SHOP_CSS + "\n" + V611_OPENING_CSS

html = src62

# 1. Title, inline local Tailwind CSS (100% offline-safe!), & V63 stylesheet injection
html = html.replace(
    "<title>1Kb 酒吧收银系统 6.2 · 终极自检修复原型</title>",
    "<title>1Kb 酒吧收银系统 6.3 · 全端可点开协同评审工作台</title>"
)
html = html.replace(
    '<script src="https://cdn.tailwindcss.com"></script>',
    f'<style id="tw-local-inline">\n{tw_css}\n</style>'
)
html = html.replace("</head>", f'<style id="v63-styles">\n{V63_STYLE_BLOCK}\n</style>\n</head>', 1)

# 2. Studio top bar upgrade (default Boss active, add quick live-order & 14:00 WeChat summary triggers)
old_header_re = re.compile(r"<!-- Studio External Control & Direct Download Bar -->[\s\S]*?</header>")
new_header = """<!-- Studio External Control Bar (6.3 Full-App Review Studio) -->
  <header class="w-full max-w-[980px] flex flex-wrap items-center justify-between gap-2 mb-2.5 px-1">
    <div class="flex items-center gap-2.5">
      <div class="w-7 h-7 rounded-lg bg-[#14141B] border border-white/[0.12] flex items-center justify-center relative">
        <span class="font-display text-xs font-bold silver-text">1K</span>
        <span class="w-1.5 h-1.5 rounded-full bg-[#C4253D] absolute -top-0.5 -right-0.5"></span>
      </div>
      <div>
        <div class="text-xs font-semibold tracking-wide text-[#F3F4F8]">1Kb 酒吧收银 6.3 · 全端协同评审工作台</div>
        <div id="hint-text" class="text-[10px] text-[#8E93A4] hidden sm:block">看板 / 桌台 / 订单 / 更多 / 客人端 100% 可点开 · 逐页定稿后直交 Claude 原样搬运</div>
      </div>
    </div>

    <div class="flex items-center gap-1.5 flex-wrap">
      <div class="flex items-center bg-[#101015] p-0.5 rounded-full border border-white/[0.09]" title="切换苹果/安卓主流手机尺寸预览适配">
        <button onclick="switchDevicePreset('se')" data-dev="se" class="dev-btn px-2 py-1 rounded-full text-[10.5px] font-mono-num text-[#8E93A4] hover:text-[#F3F4F8] transition-all">SE 375</button>
        <button onclick="switchDevicePreset('pro')" data-dev="pro" class="dev-btn px-2 py-1 rounded-full text-[10.5px] font-mono-num bg-[#E5E8F0] text-[#060609] font-medium transition-all">15 Pro</button>
        <button onclick="switchDevicePreset('max')" data-dev="max" class="dev-btn px-2 py-1 rounded-full text-[10.5px] font-mono-num text-[#8E93A4] hover:text-[#F3F4F8] transition-all">Pro Max</button>
        <button onclick="switchDevicePreset('s25')" data-dev="s25" class="dev-btn px-2 py-1 rounded-full text-[10.5px] font-mono-num text-[#8E93A4] hover:text-[#F3F4F8] transition-all">三星S25</button>
      </div>
      <div class="flex items-center bg-[#101015] p-0.5 rounded-full border border-white/[0.09]">
        <button onclick="openLoginPreview()" data-role="login" class="role-btn px-3 py-1 rounded-full text-xs font-medium text-[#8E93A4] hover:text-[#F3F4F8] transition-all">登录页</button>
        <button onclick="switchRole('boss')" data-role="boss" class="role-btn px-3 py-1 rounded-full text-xs font-medium bg-[#E5E8F0] text-[#060609] transition-all">老板</button>
        <button onclick="switchRole('staff')" data-role="staff" class="role-btn px-3 py-1 rounded-full text-xs font-medium text-[#8E93A4] hover:text-[#F3F4F8] transition-all">店员</button>
        <button onclick="switchRole('guest')" data-role="guest" class="role-btn px-3 py-1 rounded-full text-xs font-medium text-[#8E93A4] hover:text-[#F3F4F8] transition-all">客人</button>
      </div>
      <div class="flex items-center bg-[#101015] p-0.5 rounded-full border border-white/[0.09]" title="直达招客页与全屏客人邀请函">
        <button onclick="openRecruitScreen()" class="px-2.5 py-1 rounded-full text-[11px] text-[#CFD6E6] hover:text-white transition-all">招客页</button>
        <button onclick="openGuestInviteScreen('rc1',false)" class="px-2.5 py-1 rounded-full text-[11px] text-[#CFD6E6] hover:text-white transition-all">邀请页</button>
      </div>
      <div class="flex items-center bg-[#101015] p-0.5 rounded-full border border-[#C4253D]/45" title="0.6.11 新界面评审一键直达">
        <span class="text-[10px] text-[#FF8DA3] pl-2 pr-1 font-medium">0.6.11</span>
        <button onclick="jumpV611Demo('checkout')" class="px-2 py-1 rounded-full text-[10.5px] text-[#E5E8F0] hover:bg-white/10 transition-all">结账改价/券/存酒</button>
        <button onclick="jumpV611Demo('pkg')" class="px-2 py-1 rounded-full text-[10.5px] text-[#CFD6E6] hover:bg-white/10 transition-all">套餐挑酒</button>
        <button onclick="jumpV611Demo('draft')" class="px-2 py-1 rounded-full text-[10.5px] text-[#CFD6E6] hover:bg-white/10 transition-all">点单草稿</button>
        <button onclick="jumpV611Demo('member_boss')" class="px-2 py-1 rounded-full text-[10.5px] text-[#CFD6E6] hover:bg-white/10 transition-all">会员退卡/核验</button>
        <button onclick="jumpV611Demo('twotap')" class="px-2 py-1 rounded-full text-[10.5px] text-[#CFD6E6] hover:bg-white/10 transition-all">两步防误触</button>
      </div>
      <div id="login-logo-ctrl" class="flex items-center bg-[#101015] p-0.5 rounded-full border border-[#C4253D]/35" title="切换登录动效与 3 款 3D 矢量 1Kb Logo">
        <button onclick="selectLoginMotion('v1')" data-motion="v1" class="motion-btn px-2 py-1 rounded-full text-[10.5px] text-[#8E93A4] hover:text-[#F3F4F8] transition-all">V1·单光束</button>
        <button onclick="selectLoginMotion('v2')" data-motion="v2" class="motion-btn px-2 py-1 rounded-full text-[10.5px] font-medium bg-[#C4253D] text-white transition-all">V2·3D陀螺</button>
        <span class="w-[1px] h-3 bg-white/15 mx-0.5"></span>
        <button onclick="selectLoginLogo('A')" data-logo="A" class="logo-btn px-2 py-1 rounded-full text-[10.5px] font-medium bg-[#E5E8F0] text-[#060609] transition-all">3D·钛金</button>
        <button onclick="selectLoginLogo('B')" data-logo="B" class="logo-btn px-2 py-1 rounded-full text-[10.5px] text-[#8E93A4] hover:text-[#F3F4F8] transition-all">3D·棱柱</button>
        <button onclick="selectLoginLogo('C')" data-logo="C" class="logo-btn px-2 py-1 rounded-full text-[10.5px] text-[#8E93A4] hover:text-[#F3F4F8] transition-all">3D·衬线</button>
        <button onclick="triggerGyroDemoTilt()" class="px-2 py-1 rounded-full text-[10.5px] text-[#CFD6E6] hover:text-white transition-all" title="模拟手机倾斜手腕时的 3D 陀螺仪视角">↻模拟晃动</button>
        <button onclick="replayLoginMotion()" class="px-2 py-1 rounded-full text-[10.5px] text-[#FF8DA3] hover:text-white transition-all">重播</button>
      </div>
      <div id="guest-sim-table-ctrl" class="hidden items-center bg-[#101015] p-0.5 rounded-full border border-[#C4253D]/40">
        <span class="text-[10px] text-[#8E93A4] pl-2 pr-1">扫码桌</span>
        <button onclick="setSimGuestTable('A1')" data-sim-table="A1" class="sim-table-btn px-2 py-1 rounded-full text-[10px] font-medium bg-[#C4253D] text-white transition-all">A1熟桌</button>
        <button onclick="setSimGuestTable('T1')" data-sim-table="T1" class="sim-table-btn px-2 py-1 rounded-full text-[10px] text-[#8E93A4] hover:text-[#F3F4F8] transition-all">T1空台</button>
      </div>
      <button onclick="simulateV63LiveOrder()" class="px-3 py-1.5 rounded-full text-xs btn-vapor flex items-center gap-1">
        <span>⚡ 模拟买单 +¥188</span>
      </button>
      <button onclick="openWeChatRecapModal()" class="px-3 py-1.5 rounded-full text-xs btn-dark text-[#CFD6E6]">
        14:00 微信小结 ↗
      </button>
    </div>
  </header>"""
assert old_header_re.search(html), "Header not found"
html = old_header_re.sub(new_header, html, count=1)

# 3. Add left/right crimson edge mists inside phone-frame
html = html.replace(
    '<div class="vapor-horizon"></div>',
    '<div class="vapor-horizon"></div>\n    <div class="k63-side-glow-left"></div>\n    <div class="k63-side-glow-right"></div>',
    1
)

# 4. Default role to 'boss' and tab to 'dashboard', plus enrich dashboardData + reservations + team + multi-bottle locker
html = html.replace("role: 'staff',", "role: 'boss',", 1)
html = html.replace("tab: 'tables',", "tab: 'dashboard',", 1)

old_dash_data = """  bossRange: 'today',
  pulseTooltipIdx: null,
  dashboardData: {
    today: {
      rev: 5662, orders: 14, fixedDaily: 1170,
      cashRev: 680, wxRev: 3462, aliRev: 1140, groupRev: 380,
      points: [
        { t: '20:00', rev: 620, orders: 2 },
        { t: '21:00', rev: 1640, orders: 5 },
        { t: '22:00', rev: 3180, orders: 9 },
        { t: '23:00', rev: 4820, orders: 12 },
        { t: '现在', rev: 5662, orders: 14 }
      ]
    },
    week: {
      rev: 38420, orders: 96, fixedDaily: 8190,
      cashRev: 3420, wxRev: 24100, aliRev: 7800, groupRev: 3100,
      points: [
        { t: '周一', rev: 3200, orders: 9 },
        { t: '周三', rev: 5100, orders: 14 },
        { t: '周五', rev: 9800, orders: 24 },
        { t: '周六', rev: 12400, orders: 30 },
        { t: '今日', rev: 5662, orders: 14 }
      ]
    },
    month: {
      rev: 142800, orders: 368, fixedDaily: 35100,
      cashRev: 12600, wxRev: 89400, aliRev: 28200, groupRev: 12600,
      points: [
        { t: 'W1', rev: 31200, orders: 82 },
        { t: 'W2', rev: 35600, orders: 91 },
        { t: 'W3', rev: 37580, orders: 99 },
        { t: 'W4', rev: 38420, orders: 96 },
        { t: '本月', rev: 142800, orders: 368 }
      ]
    }
  },"""

new_dash_data = """  bossRange: 'today',
  bossBaselineKey: 'lastWeekDay',
  pulseTooltipIdx: null,
  dashboardData: {
    today: {
      label: '今日',
      rev: 5662, gift: 156, giftCnt: 2, disc: 302, cardTopup: 2000, cardSpend: 420, orders: 14, fixedDaily: 1170,
      wxRev: 3120, aliRev: 1180, cashRev: 862, groupRev: 500,
      points: [
        { t: '20:00', rev: 520, orders: 2 },
        { t: '21:00', rev: 1380, orders: 4 },
        { t: '22:00', rev: 3420, orders: 9 },
        { t: '23:00', rev: 4860, orders: 12 },
        { t: '现在', rev: 5662, orders: 14 }
      ],
      recent7: [3400, 3850, 4100, 3920, 4680, 5120, 5662],
      streakText: '近 7 晚趋势：连续 3 晚走高',
      baselines: {
        yesterday: { short: '昨日', tag: '昨日此时', points: [760, 2240, 4120, 5480, 6280] },
        lastWeekDay: { short: '上周四', tag: '上周四此时', points: [480, 1460, 2410, 3720, 4480] }
      },
      team: [
        { name: '阿杰', short: '杰', amt: 3380, salesAmt: 3668, orders: 6, bills: [
          { kind: 'order', table: 'V2', time: '22:48', pay: '微信', qr: true, amt: 2080, salesAmt: 2188, topupAmt: 1200, diffNote: '含本桌充卡 ¥1,200 · 赠酒 −¥68 · 优惠 −¥40', summary: 'V2 消费 + 会员充卡', items: [
            { name: '会员充卡（陈总 8842）', qty: 1, price: 1200, comm: 60, isTopup: true, tag: '充卡' },
            { name: '麦卡伦 12年单桶', qty: 1, price: 520, comm: 41.6 },
            { name: '桂花尼格罗尼', qty: 2, price: 176, comm: 14.1 },
            { name: '烟熏教父', qty: 1, price: 98, comm: 7.8 },
            { name: '迷迭香金汤力', qty: 1, price: 78, comm: 6.2 },
            { name: '黑松露薯条', qty: 1, price: 48, comm: 2.4 },
            { name: '白桃乌龙费兹', qty: 1, price: 0, comm: 0, tag: '赠' }
          ]},
          { kind: 'order', table: 'A2', time: '22:15', pay: '支付宝', qr: false, amt: 460, salesAmt: 520, diffNote: '9折 −¥60', summary: '桂花尼格罗尼×3 · 烟熏教父×2', items: [
            { name: '桂花尼格罗尼', qty: 3, price: 264, comm: 21.1 },
            { name: '烟熏教父', qty: 2, price: 196, comm: 15.7 },
            { name: '松露坚果拼盘', qty: 1, price: 60, comm: 3 }
          ]},
          { kind: 'order', table: 'T2', time: '21:42', pay: '微信', qr: true, amt: 320, salesAmt: 388, diffNote: '赠酒 −¥68', summary: '迷迭香金汤力×4 · 盐烤坚果×1', items: [
            { name: '迷迭香金汤力', qty: 4, price: 312, comm: 25 },
            { name: '盐烤坚果', qty: 1, price: 8, comm: 0.4 },
            { name: '白桃乌龙费兹', qty: 1, price: 0, comm: 0, tag: '赠' }
          ]},
          { kind: 'order', table: 'B2', time: '21:18', pay: '现金', qr: false, amt: 240, salesAmt: 292, diffNote: '抹零/优惠 −¥52', summary: '白桃乌龙费兹×2 · 迷迭香金汤力×2', items: [
            { name: '白桃乌龙费兹', qty: 2, price: 136, comm: 10.9 },
            { name: '迷迭香金汤力', qty: 2, price: 156, comm: 12.5 }
          ]},
          { kind: 'order', table: 'A5', time: '20:50', pay: '微信', qr: true, amt: 160, salesAmt: 160, diffNote: '', summary: '烟熏教父×1 · 白桃乌龙费兹×1', items: [
            { name: '烟熏教父', qty: 1, price: 92, comm: 7.4 },
            { name: '白桃乌龙费兹', qty: 1, price: 68, comm: 5.4 }
          ]},
          { kind: 'order', table: 'B3', time: '20:22', pay: '团购核销', qr: false, amt: 120, salesAmt: 120, diffNote: '', summary: '双人微醺特调套餐×1', items: [
            { name: '双人微醺特调套餐', qty: 1, price: 120, comm: 10 }
          ]},
          { kind: 'member_spend', table: 'A1', time: '22:30', pay: '会员卡扣款', qr: false, amt: 0, salesAmt: 0, cardPaid: 420, diffNote: '会员卡消费不计业绩（充卡时已计）', summary: '林先生扣卡消费 ¥420', items: [
            { name: '桂花尼格罗尼', qty: 4, price: 352, comm: 0 },
            { name: '白桃乌龙费兹', qty: 1, price: 68, comm: 0 }
          ]}
        ]},
        { name: '林夕', short: '夕', amt: 2140, salesAmt: 2268, orders: 4, bills: [
          { kind: 'order', table: 'V1', time: '22:36', pay: '微信', qr: true, amt: 1420, salesAmt: 1488, topupAmt: 800, diffNote: '含本桌充卡 ¥800 · 赠酒 −¥68', summary: 'V1 消费 + 会员充卡', items: [
            { name: '会员充卡（周女士 5910）', qty: 1, price: 800, comm: 40, isTopup: true, tag: '充卡' },
            { name: '桂花尼格罗尼', qty: 4, price: 352, comm: 28.2 },
            { name: '烟熏教父', qty: 2, price: 196, comm: 15.7 },
            { name: '黑松露薯条', qty: 2, price: 72, comm: 3.6 },
            { name: '白桃乌龙费兹', qty: 1, price: 0, comm: 0, tag: '赠' }
          ]},
          { kind: 'order', table: 'A4', time: '21:55', pay: '支付宝', qr: false, amt: 340, salesAmt: 380, diffNote: '优惠 −¥40', summary: '桂花尼格罗尼×2 · 烟熏教父×2' },
          { kind: 'order', table: 'B4', time: '21:12', pay: '微信', qr: true, amt: 220, salesAmt: 240, diffNote: '优惠 −¥20', summary: '迷迭香金汤力×3' },
          { kind: 'order', table: 'T3', time: '20:38', pay: '现金', qr: false, amt: 160, salesAmt: 160, diffNote: '', summary: '白桃乌龙费兹×2' }
        ]},
        { name: '小陈', short: '陈', amt: 780, salesAmt: 830, orders: 3, bills: [
          { kind: 'order', table: 'T4', time: '22:10', pay: '微信', qr: true, amt: 380, salesAmt: 410, diffNote: '优惠 −¥30', summary: '烟熏教父×2 · 迷迭香金汤力×2' },
          { kind: 'order', table: 'B5', time: '21:30', pay: '支付宝', qr: false, amt: 240, salesAmt: 260, diffNote: '优惠 −¥20', summary: '桂花尼格罗尼×3' },
          { kind: 'order', table: 'B6', time: '20:45', pay: '微信', qr: true, amt: 160, salesAmt: 160, diffNote: '', summary: '白桃乌龙费兹×2' }
        ]},
        { name: '周周', short: '周', amt: 562, salesAmt: 600, orders: 2, bills: [
          { kind: 'order', table: 'A6', time: '22:02', pay: '微信', qr: true, amt: 342, salesAmt: 380, diffNote: '9折 −¥38', summary: '桂花尼格罗尼×4' },
          { kind: 'order', table: 'B7', time: '21:05', pay: '现金', qr: false, amt: 220, salesAmt: 220, diffNote: '', summary: '烟熏教父×2 · 薯条×1' }
        ]},
        { name: '阿哲', short: '哲', amt: 420, salesAmt: 420, orders: 2, bills: [
          { kind: 'order', table: 'B8', time: '21:50', pay: '微信', qr: true, amt: 240, salesAmt: 240, diffNote: '', summary: '迷迭香金汤力×3' },
          { kind: 'order', table: 'T5', time: '20:40', pay: '团购核销', qr: false, amt: 180, salesAmt: 180, diffNote: '', summary: '双人套餐×1 · 小食×1' }
        ]},
        { name: '米娅', short: '娅', amt: 240, salesAmt: 260, orders: 1, bills: [
          { kind: 'order', table: 'A7', time: '21:20', pay: '微信', qr: true, amt: 240, salesAmt: 260, diffNote: '抹零 −¥20', summary: '桂花尼格罗尼×2 · 薯条×1' }
        ]},
        { name: '小北', short: '北', amt: 140, salesAmt: 140, orders: 1, bills: [
          { kind: 'order', table: 'B9', time: '20:30', pay: '支付宝', qr: false, amt: 140, salesAmt: 140, diffNote: '', summary: '白桃乌龙费兹×2' }
        ]}
      ]
    },
    yesterday: {
      label: '昨日',
      rev: 6280, gift: 320, giftCnt: 3, disc: 160, cardTopup: 1500, cardSpend: 520, orders: 16, fixedDaily: 1170,
      wxRev: 3420, aliRev: 1380, cashRev: 940, groupRev: 540,
      points: [
        { t: '20:00', rev: 760, orders: 2 },
        { t: '21:00', rev: 2240, orders: 6 },
        { t: '22:00', rev: 4120, orders: 10 },
        { t: '23:00', rev: 5480, orders: 14 },
        { t: '打烊', rev: 6280, orders: 16 }
      ],
      recent7: [3150, 3400, 3850, 4100, 3920, 5120, 6280],
      streakText: '昨日全晚收官 · 较上周三 +10%',
      baselines: {
        default: { short: '上周三', tag: '上周三全晚', points: [620, 1780, 3260, 4720, 5690] }
      },
      team: [
        { name: '林夕', short: '夕', amt: 2240, orders: 6 },
        { name: '阿杰', short: '杰', amt: 1580, orders: 4 },
        { name: '小陈', short: '陈', amt: 920, orders: 3 },
        { name: '周周', short: '周', amt: 620, orders: 2 },
        { name: '阿哲', short: '哲', amt: 460, orders: 2 },
        { name: '米娅', short: '娅', amt: 280, orders: 1 },
        { name: '小北', short: '北', amt: 180, orders: 1 }
      ]
    },
    week: {
      label: '本周',
      rev: 31840, gift: 890, giftCnt: 11, disc: 1620, cardTopup: 8500, cardSpend: 2860, orders: 82, fixedDaily: 8190,
      wxRev: 18420, aliRev: 6890, cashRev: 3630, groupRev: 2900,
      points: [
        { t: '周一', rev: 3200, orders: 9 },
        { t: '周三', rev: 4650, orders: 12 },
        { t: '周五', rev: 8120, orders: 20 },
        { t: '周六', rev: 10208, orders: 27 },
        { t: '今日', rev: 5662, orders: 14 }
      ],
      recent7: [25100, 27400, 28900, 29600, 31840],
      streakText: '近 5 周势头：稳步攀升',
      baselines: {
        default: { short: '上周同期', tag: '上周同期', points: [2800, 4900, 6600, 8950, 4480] }
      },
      team: [
        { name: '阿杰', short: '杰', amt: 11420, orders: 31 },
        { name: '林夕', short: '夕', amt: 8340, orders: 22 },
        { name: '小陈', short: '陈', amt: 4280, orders: 11 },
        { name: '周周', short: '周', amt: 3120, orders: 8 },
        { name: '阿哲', short: '哲', amt: 2180, orders: 5 },
        { name: '米娅', short: '娅', amt: 1460, orders: 3 },
        { name: '小北', short: '北', amt: 1040, orders: 2 }
      ]
    },
    month: {
      label: '本月',
      rev: 118420, gift: 3420, giftCnt: 42, disc: 6840, cardTopup: 26000, cardSpend: 11400, orders: 306, fixedDaily: 35100,
      wxRev: 69200, aliRev: 25140, cashRev: 13280, groupRev: 10800,
      points: [
        { t: 'W1', rev: 26400, orders: 69 },
        { t: 'W2', rev: 29800, orders: 77 },
        { t: 'W3', rev: 30380, orders: 78 },
        { t: 'W4', rev: 31840, orders: 82 }
      ],
      recent7: [96000, 104200, 112500, 118420],
      streakText: '近 4 月势头：月度新高',
      baselines: {
        default: { short: '上月同期', tag: '上月同期', points: [24200, 27100, 29400, 28600] }
      },
      team: [
        { name: '阿杰', short: '杰', amt: 39800, orders: 104 },
        { name: '林夕', short: '夕', amt: 29420, orders: 76 },
        { name: '小陈', short: '陈', amt: 16200, orders: 42 },
        { name: '周周', short: '周', amt: 12100, orders: 31 },
        { name: '阿哲', short: '哲', amt: 8900, orders: 23 },
        { name: '米娅', short: '娅', amt: 6800, orders: 17 },
        { name: '小北', short: '北', amt: 5200, orders: 13 }
      ]
    }
  },
  reservations: [
    { id: 'r1', table: 'A4', name: '陈小姐', guests: 4, dateLabel: '今晚', time: '23:30', staff: '阿杰', deposit: 200, overdue: false },
    { id: 'r4', table: 'V2', name: '周总', guests: 6, dateLabel: '今晚', time: '21:30', staff: '阿杰', deposit: 500, overdue: false },
    { id: 'r5', table: 'V1', name: '李小姐', guests: 5, dateLabel: '今晚', time: '22:00', staff: '林夕', deposit: 300, overdue: false },
    { id: 'r6', table: 'T4', name: '王先生', guests: 3, dateLabel: '今晚', time: '21:15', staff: '小陈', deposit: 0, overdue: false },
    { id: 'r7', table: 'A6', name: '吴女士', guests: 4, dateLabel: '今晚', time: '22:10', staff: '周周', deposit: 0, overdue: false },
    { id: 'r2', table: 'V1', name: '赵总', guests: 6, dateLabel: '明晚 12-11', time: '21:00', staff: '林夕', deposit: 500, overdue: false },
    { id: 'r3', table: 'A2', name: '许先生', guests: 3, dateLabel: '昨晚 12-09 (已过期)', time: '22:00', staff: '小陈', deposit: 100, overdue: true }
  ],
  guestLockerIdx: 0,
  guestPickupSlots: {},
  smsAutoFallback: true,
  lockerWakeTone: 'casual',
  lockerWakeTab: 'urgent',
  lockerWakeGuestTail: null,
  lockerRemindedGuests: {},
  loginUi: { mode: 'pwd', motion: 'v2', logo: 'A', signingIn: false, username: 'jones2', password: '••••••••', showPwd: false, needShop: false, shopName: '夜航船酒馆' },
  shopStaffFilter: 'all',
  shopStaffs: [
    { id: 'st1', name: '阿杰', account: 'jones2', role: '店主', group: 'mgmt', active: true, canCash: true, canBooks: true, canRefund: true, phone: '138****8801' },
    { id: 'st2', name: '林夕', account: 'linxi', role: '店长', group: 'mgmt', active: true, canCash: true, canBooks: true, canRefund: true, phone: '139****2014' },
    { id: 'st3', name: '周周', account: 'zhouzhou', role: '吧台收银', group: 'bar', active: true, canCash: true, canBooks: false, canRefund: true, phone: '136****6620' },
    { id: 'st4', name: '小陈', account: 'xiaochen', role: '首席调酒师', group: 'bar', active: true, canCash: false, canBooks: false, canRefund: false, phone: '137****9932' },
    { id: 'st5', name: '大刘', account: 'daliu', role: '外场服务员', group: 'floor', active: true, canCash: false, canBooks: false, canRefund: false, phone: '135****4418' },
    { id: 'st6', name: '安娜', account: 'anna', role: '外场服务员', group: 'floor', active: false, canCash: false, canBooks: false, canRefund: false, phone: '138****7105' }
  ],
  shopMenuCat: '全部',
  shopMenu: [
    { id: 'm1', name: '桂花尼格罗尼', cat: '招牌特调', price: 88, soldOut: false, canStore: false, commNote: '全店 8%' },
    { id: 'm2', name: '烟熏教父', cat: '招牌特调', price: 98, soldOut: false, canStore: false, commNote: '全店 8%' },
    { id: 'm3', name: '迷迭香金汤力', cat: '招牌特调', price: 78, soldOut: false, canStore: false, commNote: '全店 8%' },
    { id: 'm4', name: '白桃乌龙费兹', cat: '招牌特调', price: 68, soldOut: false, canStore: false, commNote: '全店 8%' },
    { id: 'm5', name: '麦卡伦 12年双桶', cat: '单一麦芽', price: 1280, soldOut: false, canStore: true, commNote: '单瓶定提 ¥80' },
    { id: 'm6', name: '响 和风醇韵', cat: '单一麦芽', price: 1480, soldOut: false, canStore: true, commNote: '单瓶定提 ¥100' },
    { id: 'm7', name: '浑浊 IPA 现打', cat: '精酿啤酒', price: 58, soldOut: true, canStore: false, commNote: '全店 8%' },
    { id: 'm8', name: '黑松露薯条', cat: '佐酒小食', price: 48, soldOut: false, canStore: false, commNote: '全店 8%' }
  ],
  shopRules: {
    drinkRatePct: 8,
    topupRatePct: 5,
    specials: [
      { id: 'sp1', name: '麦卡伦 12年双桶', fixedYuan: 80 },
      { id: 'sp2', name: '响 和风醇韵', fixedYuan: 100 },
      { id: 'sp3', name: '山崎 12年单一麦芽', fixedYuan: 120 }
    ],
    topupTiers: [
      { id: 'tr1', principal: 500, gift: 50, tag: '尝鲜档' },
      { id: 'tr2', principal: 1000, gift: 120, tag: '最热卖' },
      { id: 'tr3', principal: 2000, gift: 300, tag: '熟客档' },
      { id: 'tr4', principal: 5000, gift: 888, tag: 'VIP 档' }
    ]
  },"""

assert old_dash_data in html, "dashboardData block not found"
html = html.replace(old_dash_data, new_dash_data, 1)

# Enrich lockers with owner staff, lastSpend, multi-bottle expiring VIP + 7-day + expired cases
old_lockers_block = """  lockers: [
    { slot: 'A01', occupied: true, inUseTable: null, guest: '林先生', phone: '13800138842', tail: '8842', wine: '麦卡伦 12 年双桶', remain: 6, expireDays: 42, code: '1KB-8842', pref: '偏爱少糖老冰' },
    { slot: 'A02', occupied: true, inUseTable: null, guest: '周女士', phone: '13911225910', tail: '5910', wine: '响 和风醇韵', remain: 3, expireDays: 3, code: '1KB-5910', pref: '加苏打水' },
    { slot: 'A03', occupied: false, inUseTable: null },
    { slot: 'A04', occupied: false, inUseTable: null },
    { slot: 'B01', occupied: true, inUseTable: null, guest: '陆先生', phone: '13688993301', tail: '3301', wine: '拉弗格 10 年', remain: 8, expireDays: 76, code: '1KB-3301', pref: '纯饮' },
    { slot: 'B02', occupied: false, inUseTable: null }
  ],"""

new_lockers_block = """  lockers: [
    { slot: 'A01', occupied: true, inUseTable: null, guest: '林先生', phone: '13800138842', tail: '8842', wine: '麦卡伦 12 年双桶', remain: 6, expireDays: 42, code: '1KB-8842', pref: '偏爱少糖老冰', staff: '阿杰', lastSpend: 2480 },
    { slot: 'A03', occupied: true, inUseTable: null, guest: '林先生', phone: '13800138842', tail: '8842', wine: '山崎 12 年单一麦芽', remain: 4, expireDays: 28, code: '1KB-8843', pref: '大冰球纯饮', staff: '阿杰', lastSpend: 2480 },
    { slot: 'A02', occupied: true, inUseTable: null, guest: '周女士', phone: '13911225910', tail: '5910', wine: '响 和风醇韵', remain: 3, expireDays: 1, code: '1KB-5910', pref: '加苏打水', staff: '阿杰', lastSpend: 1280 },
    { slot: 'A04', occupied: true, inUseTable: null, guest: '周女士', phone: '13911225910', tail: '5910', wine: '白州 12 年', remain: 5, expireDays: 2, code: '1KB-5911', pref: '加苏打水', staff: '阿杰', lastSpend: 1280 },
    { slot: 'B01', occupied: true, inUseTable: null, guest: '陆先生', phone: '13688993301', tail: '3301', wine: '拉弗格 10 年', remain: 5, expireDays: 2, code: '1KB-3301', pref: '纯饮老冰', staff: '林夕', lastSpend: 2150 },
    { slot: 'B03', occupied: true, inUseTable: null, guest: '唐小姐', phone: '13822107745', tail: '7745', wine: '植物学家金酒', remain: 4, expireDays: 2, code: '1KB-7745', pref: '配西柚汤力', staff: '阿杰', lastSpend: 1620 },
    { slot: 'B04', occupied: true, inUseTable: null, guest: '何先生', phone: '13799018832', tail: '8832', wine: '格兰威特 15 年', remain: 6, expireDays: 3, code: '1KB-8832', pref: '大厅卡座', staff: '小陈', lastSpend: 2890 },
    { slot: 'C01', occupied: true, inUseTable: null, guest: '顾小姐', phone: '13755662019', tail: '2019', wine: '亨利爵士金酒', remain: 6, expireDays: 5, code: '1KB-2019', pref: '配青瓜汤力', staff: '阿杰', lastSpend: 960 },
    { slot: 'C02', occupied: true, inUseTable: null, guest: '沈总', phone: '13588116608', tail: '6608', wine: '格兰菲迪 15 年', remain: 4, expireDays: 6, code: '1KB-6608', pref: '包厢常客', staff: '小陈', lastSpend: 3600 },
    { slot: 'B02', occupied: true, inUseTable: null, guest: '许先生', phone: '13966004412', tail: '4412', wine: '尊尼获加蓝牌', remain: 4, expireDays: -2, code: '1KB-4412', pref: '纯饮配矿泉水', staff: '林夕', lastSpend: 1480 },
    { slot: 'C03', occupied: true, inUseTable: null, guest: '方女士', phone: '13811093327', tail: '3327', wine: '麦卡伦 15 年', remain: 5, expireDays: -5, code: '1KB-3327', pref: '老冰球慢饮', staff: '阿杰', lastSpend: 3260 }
  ],"""
assert old_lockers_block in html, "lockers block not found"
html = html.replace(old_lockers_block, new_lockers_block, 1)

# 5. Update adjustRevenue so team[0] & recent7 also stay live-synced across all views!
html = html.replace(
    "d.points[d.points.length - 1].orders = d.orders;\n  });",
    "d.points[d.points.length - 1].orders = d.orders;\n    if (d.recent7 && d.recent7.length) d.recent7[d.recent7.length - 1] = d.rev;\n    if (d.team && d.team.length) { d.team[0].amt = Math.max(0, d.team[0].amt + delta); d.team[0].orders = Math.max(0, d.team[0].orders + orderDelta); }\n  });",
    1
)

# 6. Router & Bottom Nav: Boss 5-Tab with Center AI (看板 / 桌台 / AI / 订单 / 更多); Staff stays 3-Tab
old_router = """  if (state.subScreen === 'commissions') { body.innerHTML = renderCommissionsView(); navWrap.innerHTML = ''; return; }

  if (state.tab === 'dashboard') body.innerHTML = renderBossDashboard();
  else if (state.tab === 'tables') body.innerHTML = renderTablesView();
  else if (state.tab === 'orders') body.innerHTML = renderOrdersView();
  else body.innerHTML = renderMoreView();
  navWrap.innerHTML = renderBottomNav();
}

function renderBottomNav() {
  const tabs = state.role === 'boss'
    ? [{ id: 'dashboard', label: '看板' }, { id: 'tables', label: '桌台' }, { id: 'orders', label: '订单' }, { id: 'more', label: '更多' }]
    : [{ id: 'tables', label: '桌台' }, { id: 'orders', label: '订单' }, { id: 'more', label: '更多' }];
  return `
    <nav class="floating-nav rounded-full p-1.5 flex items-center justify-around">
      ${tabs.map(t => {
        const active = state.tab === t.id;
        return `
          <button onclick="switchTab('${t.id}')" class="flex-1 py-2 rounded-full text-xs transition-all flex items-center justify-center gap-1.5 ${active ? 'bg-[#E5E8F0] text-[#060609] font-semibold' : 'text-[#8E93A4]'}">
            ${active ? '<span class="w-1.5 h-1.5 rounded-full bg-[#C4253D]"></span>' : ''}<span>${t.label}</span>
          </button>`;
      }).join('')}
    </nav>`;
}"""

new_router = """  if (state.subScreen === 'login') { stopV63BoardLoops(); body.innerHTML = renderLoginView(); navWrap.innerHTML = ''; mountV63LoginMotion(); return; }
  stopV63LoginMotion();
  if (state.subScreen === 'recruit') { stopV63BoardLoops(); body.innerHTML = renderRecruitView(); navWrap.innerHTML = ''; return; }
  if (state.subScreen === 'guest_invite') { stopV63BoardLoops(); body.innerHTML = renderGuestInviteScreen(); navWrap.innerHTML = ''; return; }
  if (state.subScreen === 'commissions') { body.innerHTML = renderCommissionsView(); navWrap.innerHTML = ''; return; }
  if (state.subScreen === 'reservations') { body.innerHTML = renderReservationsView(); navWrap.innerHTML = ''; return; }
  if (state.subScreen === 'shop_staff') { body.innerHTML = renderShopStaffView(); navWrap.innerHTML = ''; return; }
  if (state.subScreen === 'shop_menu') { body.innerHTML = renderShopMenuView(); navWrap.innerHTML = ''; return; }
  if (state.subScreen === 'shop_tables') { body.innerHTML = renderShopTablesView(); navWrap.innerHTML = ''; return; }
  if (state.subScreen === 'shop_rules') { body.innerHTML = renderShopRulesView(); navWrap.innerHTML = ''; return; }

  stopV63BoardLoops();
  if (state.tab === 'dashboard') {
    body.innerHTML = renderBossDashboard();
    mountV63BoardInteractive();
  } else if (state.tab === 'tables') {
    body.innerHTML = renderTablesView();
  } else if (state.tab === 'orders') {
    body.innerHTML = renderOrdersView();
  } else {
    body.innerHTML = renderMoreView();
  }
  navWrap.innerHTML = renderBottomNav();
}

function renderBottomNav() {
  const tabs = state.role === 'boss'
    ? [
        { id: 'dashboard', label: '看板' },
        { id: 'tables', label: '桌台' },
        { id: 'orders', label: '订单' },
        { id: 'more', label: '更多' }
      ]
    : [
        { id: 'tables', label: '桌台' },
        { id: 'orders', label: '订单' },
        { id: 'more', label: '更多' }
      ];
  return `
    <nav class="floating-nav rounded-full p-1.5 flex items-center justify-around">
      ${tabs.map(t => {
        const active = state.tab === t.id;
        return `
          <button onclick="switchTab('${t.id}')" class="flex-1 py-2 rounded-full text-xs transition-all flex items-center justify-center gap-1.5 ${active ? 'bg-[#E5E8F0] text-[#060609] font-semibold' : 'text-[#8E93A4]'}">
            ${active ? '<span class="w-1.5 h-1.5 rounded-full bg-[#C4253D]"></span>' : ''}<span>${t.label}</span>
          </button>`;
      }).join('')}
    </nav>`;
}"""
assert old_router in html, "Router/BottomNav block not found"
html = html.replace(old_router, new_router, 1)

# Demo tables showcase ALL 6 boss-defined states cleanly on one 3x3 grid:
# A1/A3 = 后结(蓝), A4 = 预订(紫), B1 = 开台(红, 刚开台0酒水), T1 = 开台消费(威士忌古铜, 已付¥268), B2 = 待清台(霜白虚线), A2/V1/T2 = 空台(黑)
assert "{ id: 'B2', area: '吧台', seats: 2, status: 'pending_clear'," in html, "B2 mock not found"
html = html.replace(
    "{ id: 'B2', area: '吧台', seats: 2, status: 'pending_clear', guests: 2, staff: '林夕', openedAt: '20:30', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '已结清 ¥340', subBills: [] },",
    "{ id: 'B2', area: '吧台', seats: 2, status: 'empty', guests: 0, staff: '', openedAt: '', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', subBills: [] },",
    1
)
assert "{ id: 'T1', area: '露台', seats: 4, status: 'empty', guests: 0, staff: '', openedAt: '', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', subBills: [] }," in html, "T1 mock not found"
html = html.replace(
    "{ id: 'T1', area: '露台', seats: 4, status: 'empty', guests: 0, staff: '', openedAt: '', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', subBills: [] },",
    "{ id: 'T1', area: '露台', seats: 4, status: 'occupied', guests: 2, staff: '小陈', openedAt: '22:18', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', subBills: [{ label: '主单', partialPaid: 0, partialLogs: [], items: [{ uid: 't1_i1', name: '桂花尼格罗尼', spec: '老冰球 · 客人扫码', qty: 2, price: 88, state: 'served', gifted: false, paidOnline: true, isBottle: false, isGroupPkg: false, rushed: false }, { uid: 't1_i2', name: '松露薯条', spec: '热食 · 客人扫码', qty: 1, price: 92, state: 'served', gifted: false, paidOnline: true, isBottle: false, isGroupPkg: false, rushed: false }] }] },",
    1
)
html = html.replace(
    "{ id: 'V1', area: '包厢', seats: 8, status: 'empty', guests: 0, staff: '', openedAt: '', minSpend: 2000, deposit: 0, linkedTo: null, vipHint: '', subBills: [] }\n  ],",
    "{ id: 'V1', area: '包厢', seats: 8, status: 'empty', guests: 0, staff: '', openedAt: '', minSpend: 2000, deposit: 0, linkedTo: null, vipHint: '', subBills: [] },\n    { id: 'T2', area: '露台', seats: 4, status: 'empty', guests: 0, staff: '', openedAt: '', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', subBills: [] }\n  ],",
    1
)
assert "id: 'B1', area: '吧台', seats: 2, status: 'precheck', guests: 2, staff: '阿杰', openedAt: '21:10', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '',\n      subBills: [{ label: '主单', partialPaid: 0, partialLogs: [], items: [{ uid: 'i7', name: '迷迭香金汤力', spec: '标准冰', qty: 2, price: 78, state: 'served', gifted: false, paidOnline: false, isBottle: false, isGroupPkg: false, rushed: false }] }]" in html, "B1 mock not found"
html = html.replace(
    "id: 'B1', area: '吧台', seats: 2, status: 'precheck', guests: 2, staff: '阿杰', openedAt: '21:10', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '',\n      subBills: [{ label: '主单', partialPaid: 0, partialLogs: [], items: [{ uid: 'i7', name: '迷迭香金汤力', spec: '标准冰', qty: 2, price: 78, state: 'served', gifted: false, paidOnline: false, isBottle: false, isGroupPkg: false, rushed: false }] }]",
    "id: 'B1', area: '吧台', seats: 2, status: 'occupied', guests: 2, staff: '阿杰', openedAt: '23:12', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '',\n      subBills: [{ label: '主单', partialPaid: 0, partialLogs: [], items: [] }]",
    1
)

# 6B. Upgrade TablesView to 3-column grid (一行3桌) & plain-Chinese '稍后上' label instead of '挂起'
start_tbl = html.index("// ==================== 1. Tables View ====================")
end_tbl = html.index("// ==================== Live Event Routing & Claim ====================")

NEW_TABLES_SECTION = r"""// ==================== 1. Tables View 6.3 (Frameless HUD + 5-Hue High-Contrast Sculpted 3-Col Grid) ====================
function selectTableStatus(st) {
  if (state.statusFilter === st) {
    state.statusFilter = 'all';
  } else {
    state.statusFilter = st;
    state.areaFilter = '全部';
  }
  renderApp();
}

function selectTableArea(area) {
  state.areaFilter = area;
  state.statusFilter = 'all';
  renderApp();
}

// Automatic 5-State Table Classifier (Zero pending_clear step: settle directly frees table to 空台!):
// 1. empty = 空台 (黑)
// 2. reserved = 预订 (紫)
// 3. opened = 开台 (红: 已开台未点酒 spend===0)
// 4. paid = 开台消费 (威士忌古铜: spend>0 && unpaid===0, 已付消费中)
// 5. postpay = 后结 (冰川蓝: unpaid>0, 挂账消费中/未结)
function getTableVisualState(t) {
  if (t.status === 'empty' || t.status === 'pending_clear') return 'empty';
  if (t.status === 'reserved') return 'reserved';
  const spend = tableTotalSpend(t);
  const unpaid = tableUnpaidSpend(t);
  if (spend === 0) return 'opened';
  if (unpaid === 0) return 'paid';
  return 'postpay';
}

function renderTablesView() {
  const counts = { empty: 0, reserved: 0, opened: 0, paid: 0, postpay: 0 };
  state.tables.forEach(t => { counts[getTableVisualState(t)]++; });

  const cashCallList = state.tables.filter(t => t.cashCall && ['precheck', 'occupied'].includes(t.status) && tableUnpaidSpend(t) > 0);
  const cashCallAmt = cashCallList.reduce((s, t) => s + tableUnpaidSpend(t), 0);

  const areas = ['全部', '大厅', '吧台', '露台', '包厢'];
  const filtered = state.tables.filter(t => {
    if (state.areaFilter !== '全部' && t.area !== state.areaFilter) return false;
    if (state.statusFilter === 'all') return true;
    return getTableVisualState(t) === state.statusFilter;
  });

  const legend = [
    { id: 'empty', label: '空台', num: counts.empty, dot: 'k63-dot-empty', color: '#B8C0D2' },
    { id: 'reserved', label: '预订', num: counts.reserved, dot: 'k63-dot-purple', color: '#D7C2FF' },
    { id: 'opened', label: '开台', num: counts.opened, dot: 'k63-dot-amber', color: '#F9CF7E' },
    { id: 'paid', label: '消费', num: counts.paid, dot: 'k63-dot-red', color: '#FF7892' },
    { id: 'postpay', label: '后结', num: counts.postpay, dot: 'k63-dot-blue', color: '#90BCFF' }
  ];

  return `
    <div class="flex-1 flex flex-col overflow-hidden">
      <!-- Top Row: Area Tabs Aligned with WeChat Capsule -->
      <div class="k63-area-top no-scrollbar">
        ${areas.map(a => {
          const isAreaActive = a === '全部'
            ? (state.areaFilter === '全部' && state.statusFilter === 'all')
            : (state.areaFilter === a && state.statusFilter === 'all');
          return `<button onclick="selectTableArea('${a}')" class="k63-area-btn${isAreaActive ? ' k63-area-btn-on' : ''}">${a}</button>`;
        }).join('')}
      </div>

      <!-- Single-Row Frameless 5-State Legend & Filter Bar -->
      <div class="k63-status-row">
        ${legend.map(s => `
          <button onclick="selectTableStatus('${s.id}')" class="k63-dot-btn${state.statusFilter===s.id ? ' k63-dot-btn-on' : ''}">
            <span class="k63-dot ${s.dot}"></span>
            <span>${s.label}</span>
            <span class="font-mono-num" style="color:${s.color};font-weight:500;">${s.num}</span>
          </button>`).join('')}
      </div>

      ${cashCallList.length > 0 ? `
        <button onclick="openPendingCashSheet()" class="k63-cash-bar font-mono-num">
          <span>● 吧台待收现金 · ${cashCallList.map(x => x.id).join('/')} 呼叫收银</span>
          <span style="font-weight:600;">${fmt(cashCallAmt)} 去入箱 ›</span>
        </button>` : ''}

      ${(() => {
        const rcInfo = getRecruitBadgeSummary();
        return `
          <button onclick="openRecruitScreen()" class="k63-rc-entry-bar">
            <span class="flex items-center gap-2 min-w-0">
              ${rcInfo.pending ? '<span class="k63-rc-dot"></span>' : ''}
              <span class="truncate">${rcInfo.pending ? `招客 · ${rcInfo.pending} 条留位要处理` : `招客 · 今晚 ${rcInfo.todo} 位可约`}</span>
            </span>
            <span class="text-[#9EA6BA] shrink-0">打开 ›</span>
          </button>`;
      })()}

      <!-- 3-Column 5-State Luxury Dark-Glass Sculpted Floor Grid -->
      <div class="k63-tbl-grid no-scrollbar">
        ${filtered.length === 0 ? '<div class="col-span-3 py-12 text-center text-xs text-[#63697B]">该状态下暂无桌台</div>' : ''}
        ${filtered.map(t => renderTableCard(t)).join('')}
      </div>
    </div>`;
}

function renderTableCard(t) {
  const vs = getTableVisualState(t);
  const unpaid = tableUnpaidSpend(t);
  const spend = tableTotalSpend(t);
  const pct = t.minSpend > 0 ? Math.min(100, Math.round((spend / t.minSpend) * 100)) : 0;

  if (vs === 'empty') {
    return `
      <button onclick="openEmptyTableSheet('${t.id}')" class="k63-tbl-card k63-tbl-empty">
        <div class="flex items-center justify-between w-full">
          <span class="font-display text-[16px] font-medium k63-empty-id">${t.id}</span>
          <span class="text-[10px] k63-empty-sub">${t.seats}座</span>
        </div>
        <div class="w-full">
          <div class="text-[11px] k63-empty-sub">空台</div>
          ${t.minSpend > 0 ? `<div class="text-[9.5px] k63-empty-id font-mono-num mt-1">低消 ${fmt(t.minSpend)}</div>` : ''}
        </div>
      </button>`;
  }
  if (vs === 'reserved') {
    return `
      <button onclick="openReservedTableSheet('${t.id}')" class="k63-tbl-card k63-tbl-res">
        <div class="flex items-center justify-between w-full gap-1">
          <span class="font-display text-[16px] font-semibold text-[#F4F6FA]">${t.id}</span>
          <span class="k63-purple-pill font-mono-num">订 ${t.reserveTime}</span>
        </div>
        <div class="w-full">
          <div class="text-[12px] font-medium text-[#F4F6FA] truncate">${t.reserveName} · ${t.guests}人</div>
          <div class="k63-purple-sub font-mono-num truncate">${t.deposit > 0 ? '定金 ' + fmt(t.deposit) : '已锁台'}</div>
        </div>
      </button>`;
  }
  if (vs === 'opened') {
    return `
      <button onclick="openTableDetail('${t.id}')" class="k63-tbl-card k63-tbl-opened">
        <div class="flex items-center justify-between w-full gap-1">
          <span class="font-display text-[16px] font-semibold text-[#FFFFFF]">${t.id}</span>
          <span class="text-[10px] k63-amber-badge">${t.guests}人</span>
        </div>
        <div class="w-full">
          <div class="k63-tbl-amt font-mono-num">¥0</div>
          <div class="k63-amber-sub">已开台 · 待点酒</div>
          <div class="flex items-center justify-between text-[10px] text-[#9DA4B8] mt-2">
            <span class="truncate">${t.staff || '未认领'}</span>
            <span class="font-mono-num text-[#6B7184]">${t.openedAt}</span>
          </div>
        </div>
      </button>`;
  }
  if (vs === 'paid') {
    return `
      <button onclick="openTableDetail('${t.id}')" class="k63-tbl-card k63-tbl-paid">
        <div class="flex items-center justify-between w-full gap-1">
          <div class="flex items-center gap-1 min-w-0">
            <span class="font-display text-[16px] font-semibold text-[#FFFFFF]">${t.id}</span>
            ${t.subBills.length > 1 ? `<span class="k63-tbl-tag">搭${t.subBills.length}</span>` : ''}
          </div>
          <span class="text-[10px] k63-red-badge">${t.guests}人</span>
        </div>
        <div class="w-full">
          <div class="k63-tbl-amt font-mono-num truncate">${fmt(spend)}</div>
          <div class="k63-red-sub">已付消费中</div>
          <div class="flex items-center justify-between text-[10px] text-[#9DA4B8] mt-2">
            <span class="truncate">${t.staff || '未认领'}</span>
            <span class="font-mono-num text-[#6B7184]">${t.openedAt}</span>
          </div>
        </div>
      </button>`;
  }

  // vs === 'postpay' (后结 · 冰川蓝)
  return `
    <button onclick="openTableDetail('${t.id}')" class="k63-tbl-card k63-tbl-postpay">
      <div class="flex items-center justify-between w-full gap-1">
        <div class="flex items-center gap-1 min-w-0">
          <span class="font-display text-[16px] font-semibold text-[#FFFFFF]">${t.id}</span>
          ${t.linkedTo ? `<span class="k63-tbl-tag">联</span>` : ''}
          ${t.subBills.length > 1 ? `<span class="k63-tbl-tag">搭${t.subBills.length}</span>` : ''}
        </div>
        <span class="text-[10px] shrink-0 ${t.cashCall ? 'k63-red-badge' : 'k63-blue-badge'}">${t.cashCall ? '现金呼吧台' : t.guests + '人'}</span>
      </div>
      <div class="w-full">
        <div class="k63-tbl-amt font-mono-num truncate">${fmt(unpaid)}</div>
        <div class="${t.cashCall ? 'k63-red-sub' : 'k63-blue-sub'} truncate">${t.cashCall ? '待吧台收现' : '后结未付'}</div>
        <div class="flex items-center justify-between text-[10px] text-[#9DA4B8] mt-2">
          <span class="truncate">${t.staff || '未认领'}</span>
          <span class="font-mono-num text-[#6B7184]">${t.openedAt}</span>
        </div>
        ${t.minSpend > 0 ? `
          <div class="k63-min-track">
            <div class="${pct >= 100 ? 'k63-min-done' : 'k63-min-ing'}" style="width:${pct}%"></div>
          </div>` : ''}
      </div>
    </button>`;
}

// ==================== 6.3 Role-Isolated Cash Control (Waiter = QR Only + Call Cashier; Boss/Cashier = Cash Drawer Confirm) ====================
function openStaffQrPaySheet(tid) {
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  const sb = t.subBills[state.activeSubBillIdx] || t.subBills[0];
  const unpaid = sb ? subBillUnpaid(sb) : tableUnpaidSpend(t);
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/82 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
        <div class="flex items-center justify-between">
          <div>
            <div class="text-sm font-semibold text-[#F4F6FA]">${t.id} 桌 · 亮码请客人扫码买单</div>
            <div class="text-[11px] text-[#9298AA] mt-0.5">客人扫码直进系统通道 · 业绩提成 100% 归属 ${t.staff || state.currentStaff}</div>
          </div>
          <button onclick="openTableDetail('${t.id}')" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>

        <!-- Dark-room high-contrast pure white QR card (GEMINI.md iron rule) -->
        <div class="rounded-2xl bg-white p-5 flex flex-col items-center gap-2.5 text-[#060609]">
          <div class="font-mono-num text-2xl font-semibold tracking-tight">${fmt(unpaid)}</div>
          <div style="width:152px;height:152px;padding:10px;border-radius:12px;background:#FFFFFF;border:1.5px solid #060609;display:grid;grid-template-columns:repeat(7,1fr);gap:3px;">
            ${[1,1,1,0,1,1,1, 1,0,1,1,1,0,1, 1,1,1,0,1,1,1, 0,1,0,1,0,1,0, 1,1,1,1,0,1,1, 1,0,1,0,1,0,1, 1,1,1,0,1,1,0].map(v => `<span style="background:${v?'#060609':'#FFFFFF'};border-radius:2px;"></span>`).join('')}
          </div>
          <div class="text-[11px] font-medium" style="color:#3A3E4A;">微信 / 支付宝扫一扫 · 绑定 ${t.id} 桌自动核销</div>
        </div>

        <button onclick="simulateGuestQrSettle('${t.id}')" class="w-full py-3 rounded-full btn-vapor text-xs">模拟客人已扫码付款（自动到账）</button>

        <div class="pt-1 border-t border-white/[0.06] flex items-center justify-between gap-2">
          <div class="text-[10.5px] text-[#8E93A4]">服务员无手工收现权限 · 现金交吧台</div>
          <button onclick="requestCashierForCash('${t.id}')" class="px-3.5 py-2 rounded-full btn-dark text-[11px] text-[#FF8DA3]">客人付现金 · 呼吧台</button>
        </div>
      </div>
    </div>`);
}

function simulateGuestQrSettle(tid) {
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  const amt = tableUnpaidSpend(t);
  adjustRevenue('wx', amt, 1);
  state.orders.unshift({ id: uid(), table: t.id, time: '刚刚', total: amt, pay: '客人扫码 · 微信', channel: 'wx', staff: t.staff || state.currentStaff, tag: '通道直付', reversed: false, lines: t.subBills.flatMap(sb => sb.items.map(i => ({ name: i.name, qty: i.qty, price: i.price }))) });
  t.status = 'empty';
  t.cashCall = false;
  t.guests = 0; t.staff = ''; t.openedAt = ''; t.vipHint = '';
  t.subBills = [];
  closeOverlay();
  renderApp();
  showToast(`${t.id} 客人已扫码付清 ${fmt(amt)}，业绩已归属，桌台恢复空台`);
}

function requestCashierForCash(tid) {
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  t.status = 'precheck';
  t.cashCall = true;
  closeOverlay();
  renderApp();
  showToast(`已呼叫吧台收银处理 ${t.id} 现金买单（外场无手工收现权限）`, true);
}

function openPendingCashSheet() {
  const list = state.tables.filter(t => t.cashCall && ['precheck', 'occupied'].includes(t.status) && tableUnpaidSpend(t) > 0);
  const isCashier = state.role === 'boss';
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5">
        <div class="flex items-center justify-between">
          <div>
            <div class="text-sm font-semibold text-[#F4F6FA]">吧台待收现金 · ${list.length} 桌</div>
            <div class="text-[11px] text-[#9298AA] mt-0.5">${isCashier ? '收到钞票后由吧台确认入箱，盲盘交班严密对账' : '外场服务员无现金入箱权限，请交由吧台收银确认'}</div>
          </div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>

        ${list.length === 0 ? '<div class="py-8 text-center text-xs text-[#6B7184]">当前无待收现金桌台</div>' : list.map(t => {
          const amt = tableUnpaidSpend(t);
          return `
            <div class="p-3.5 rounded-2xl card-crimson space-y-3">
              <div class="flex items-center justify-between">
                <div>
                  <div class="text-sm font-semibold text-[#F4F6FA]">${t.id} 桌 · ${t.staff || '值班'}呼叫现金买单</div>
                  <div class="text-[10.5px] text-[#9DA4B8] mt-0.5 font-mono-num">${t.guests}人 · 开台 ${t.openedAt}</div>
                </div>
                <div class="font-mono-num text-lg font-medium text-[#FF8DA3]">${fmt(amt)}</div>
              </div>
              ${isCashier ? `
                <div class="grid grid-cols-3 gap-2">
                  <button onclick="openTableDetail('${t.id}')" class="py-2.5 rounded-full btn-dark text-[11px]">看账单</button>
                  <button onclick="confirmCashDrawerIn('${t.id}')" class="col-span-2 py-2.5 rounded-full btn-vapor text-[11px]">收到钞票 · 确认现金入箱</button>
                </div>` : `
                <div class="py-2 px-3 rounded-xl bg-white/[0.04] text-[11px] text-[#9DA4B8] text-center">等待吧台收银员 / 老板确认收现入箱…</div>`}
            </div>`;
        }).join('')}
      </div>
    </div>`);
}

function confirmCashDrawerIn(tid) {
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  const amt = tableUnpaidSpend(t);
  adjustRevenue('cash', amt, 1);
  state.orders.unshift({ id: uid(), table: t.id, time: '刚刚', total: amt, pay: '现金（吧台入箱）', channel: 'cash', staff: t.staff || '吧台', tag: '现金已入箱', reversed: false, lines: t.subBills.flatMap(sb => sb.items.map(i => ({ name: i.name, qty: i.qty, price: i.price }))) });
  t.status = 'empty';
  t.cashCall = false;
  t.guests = 0; t.staff = ''; t.openedAt = ''; t.vipHint = '';
  t.subBills = [];
  closeOverlay();
  renderApp();
  showToast(`${t.id} 现金 ${fmt(amt)} 已确认入本班钱箱，桌台恢复空台`);
}

"""
html = html[:start_tbl] + NEW_TABLES_SECTION + html[end_tbl:]

# 6C. Role-isolate TableDetailSheet checkout button: Staff role NEVER sees manual cashier checkout screen!
old_detail_footer = """        <div class="px-5 py-4 border-t border-white/[0.08] bg-[#0B0B10] grid grid-cols-3 gap-2">
          <button onclick="startOrdering()" class="py-3 rounded-full btn-dark text-xs font-medium text-[#F3F4F8]">加单</button>
          ${canQuickFinish
            ? `<button onclick="finishAlreadyPaidSubBill()" class="col-span-2 py-3 rounded-full btn-silver text-xs">已付清 · ${t.subBills.length > 1 ? '结束本子单' : '结束并待清台'}</button>`
            : `<button onclick="startCheckout()" class="col-span-2 py-3 rounded-full btn-vapor text-xs">去结账 ${unpaid > 0 ? '· ' + fmt(unpaid) : '· ¥0'}</button>`}
        </div>"""

new_detail_footer = """        <div class="px-5 py-4 border-t border-white/[0.08] bg-[#0B0B10] grid grid-cols-3 gap-2">
          <button onclick="startOrdering()" class="py-3 rounded-full btn-dark text-xs font-medium text-[#F3F4F8]">加单</button>
          ${canQuickFinish
            ? `<button onclick="finishAlreadyPaidSubBill()" class="col-span-2 py-3 rounded-full btn-silver text-xs">已付清 · ${t.subBills.length > 1 ? '结束本子单' : '结束并恢复空台'}</button>`
            : state.role === 'staff'
              ? `<button onclick="openStaffQrPaySheet('${t.id}')" class="col-span-2 py-3 rounded-full btn-vapor text-xs">让客人扫码买单 ${unpaid > 0 ? '· ' + fmt(unpaid) : ''}</button>`
              : `<button onclick="startCheckout()" class="col-span-2 py-3 rounded-full btn-vapor text-xs">去结账 ${unpaid > 0 ? '· ' + fmt(unpaid) : '· ¥0'}</button>`}
        </div>"""
assert old_detail_footer in html, "TableDetailSheet footer not found"
html = html.replace(old_detail_footer, new_detail_footer, 1)
# Directly free table to empty on settlement (no pending_clear step!)
html = html.replace("t.status = 'pending_clear';\n    t.vipHint = '扫码已全额付清';", "t.status = 'empty';\n    t.guests = 0; t.staff = ''; t.openedAt = ''; t.vipHint = '';")
html = html.replace("showToast(`${t.id} 已结束并转入待清台`);", "showToast(`${t.id} 已结清并恢复空台`);")
html = html.replace("m.t.status = 'pending_clear';", "m.t.status = 'empty'; m.t.guests = 0; m.t.staff = ''; m.t.openedAt = '';")
html = html.replace("m.linkedT.status = 'pending_clear';", "m.linkedT.status = 'empty'; m.linkedT.guests = 0; m.linkedT.staff = ''; m.linkedT.openedAt = '';")

# 7. Upgrade EmptyTableSheet with 0.5.5 Reservation Lock anti-misclick mode
old_empty_sheet_end = """        <div class="grid grid-cols-3 gap-2 pt-1">
          <button onclick="confirmOpenTable('${tid}', false)" class="py-3 rounded-full btn-dark text-xs">仅开台</button>
          <button onclick="confirmOpenTable('${tid}', true)" class="col-span-2 py-3 rounded-full btn-vapor text-xs">开台并点单</button>
        </div>
      </div>
    </div>`);
}"""

new_empty_sheet_end = """        <div>
          <button onclick="state.openForm.reserveMode=!state.openForm.reserveMode;renderEmptyTableSheet('${tid}')" class="text-[11px] text-[#CFD6E6] flex items-center gap-1.5">
            <span>预订锁台（0.5.5 防误点模式）</span><span>${f.reserveMode ? '▴' : '▾'}</span>
          </button>
          ${f.reserveMode ? `
            <div class="mt-2.5 p-3 rounded-xl bg-white/[0.03] border border-[#C4253D]/30 space-y-2.5">
              <div class="grid grid-cols-2 gap-2">
                <input value="${f.reserveName || '林小姐'}" oninput="state.openForm.reserveName=this.value" placeholder="客人称呼" class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.09] text-xs text-[#F3F4F8] outline-none" />
                <input value="${f.reserveTime || '23:30'}" oninput="state.openForm.reserveTime=this.value" placeholder="到店时间" class="px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.09] text-xs font-mono-num text-[#F3F4F8] outline-none" />
              </div>
              <div class="flex items-center justify-between text-[11px] text-[#8E93A4]">
                <span>预收定金（到店抵扣 · 不算实收）</span>
                <div class="flex gap-1.5">
                  ${[0, 200, 500].map(v => `<button onclick="state.openForm.reserveDeposit=${v};renderEmptyTableSheet('${tid}')" class="px-2.5 py-1 rounded-full text-[10px] font-mono-num ${(f.reserveDeposit ?? 200)===v ? 'btn-silver' : 'btn-dark'}">${v===0?'无':'¥'+v}</button>`).join('')}
                </div>
              </div>
              <button onclick="confirmLockReserveTable('${tid}')" class="w-full py-3 rounded-full btn-vapor text-xs">确认预订锁台（今晚）</button>
            </div>` : ''}
        </div>

        ${!f.reserveMode ? `
          <div class="grid grid-cols-3 gap-2 pt-1">
            <button onclick="confirmOpenTable('${tid}', false)" class="py-3 rounded-full btn-dark text-xs">仅开台</button>
            <button onclick="confirmOpenTable('${tid}', true)" class="col-span-2 py-3 rounded-full btn-vapor text-xs">开台并点单</button>
          </div>` : ''}
      </div>
    </div>`);
}

function confirmLockReserveTable(tid) {
  const t = state.tables.find(x => x.id === tid);
  const f = state.openForm;
  const dep = f.reserveDeposit ?? 200;
  const rName = f.reserveName || '林小姐';
  const rTime = f.reserveTime || '23:30';
  t.status = 'reserved'; t.guests = f.guests; t.staff = f.staff; t.deposit = dep;
  t.reserveName = rName; t.reserveTime = rTime;
  t.vipHint = dep > 0 ? `预订留台 · 已预收 ${fmt(dep)}` : '预订留台';
  state.reservations.unshift({ id: uid(), table: tid, name: rName, guests: f.guests, dateLabel: '今晚', time: rTime, staff: f.staff, deposit: dep, overdue: false });
  closeOverlay(); renderApp();
  showToast(`${tid} 已锁定今晚预订（${rName} ${rTime}）`);
}"""
assert old_empty_sheet_end in html, "EmptyTableSheet end not found"
html = html.replace(old_empty_sheet_end, new_empty_sheet_end, 1)

# 8. Replace renderBossDashboard() with our 100% finalized-so-far 6.3 Boss Dashboard + Canvas 2D Pulse + AI Assistant 3-Row Swipeable Roller + Top-3 Podium + Modals
start_boss = html.index("// ==================== 5. Boss Dashboard ====================")
end_boss = html.index("function openExpenseDetailModal()")

NEW_BOSS_SECTION = r"""// ==================== 5. Boss Dashboard 6.3 (MAP: v62/views/BossDashboard.vue) ====================
function v63ActiveBaseline(d) {
  if (state.bossRange === 'today') return d.baselines[state.bossBaselineKey] || d.baselines.lastWeekDay;
  return d.baselines.default;
}

function selectV63Baseline(key) {
  if (state.bossRange !== 'today' || state.bossBaselineKey === key) return;
  state.bossBaselineKey = key;
  renderApp();
  const b = v63ActiveBaseline(state.dashboardData.today);
  showToast(`对比虚线已切换为：${b.tag}`);
}

function renderBossDashboard() {
  const d = state.dashboardData[state.bossRange];
  const gross = d.rev + (d.gift || 0) + (d.disc || 0) + (d.cardSpend || 0);
  const avg = d.orders ? Math.round(d.rev / d.orders) : 0;
  const floating = totalActiveUnpaid();
  const base = v63ActiveBaseline(d);

  // Dual comparison chips (Today: 较昨日 + 较上周四; Week/Month: single)
  let cmpHtml = '';
  if (state.bossRange === 'today') {
    const entries = [
      { key: 'yesterday', label: '较昨日', b: d.baselines.yesterday },
      { key: 'lastWeekDay', label: `较${d.baselines.lastWeekDay.short}`, b: d.baselines.lastWeekDay }
    ];
    cmpHtml = entries.map(e => {
      const bVal = e.b.points[e.b.points.length - 1];
      const diff = d.rev - bVal;
      const pct = bVal > 0 ? Math.round((diff / bVal) * 100) : 0;
      const sign = diff >= 0 ? '+' : '−';
      const on = state.bossBaselineKey === e.key ? ' k63-cmp-chip-on' : '';
      const down = diff < 0 ? ' k63-cmp-val-down' : '';
      return `
        <button class="k63-cmp-chip${on}" onclick="selectV63Baseline('${e.key}')">
          <span><span class="k63-cmp-dash"></span>${e.label}</span>
          <span class="k63-cmp-val font-mono-num${down}">${sign}${fmt(Math.abs(diff))}<span class="k63-cmp-pct">${sign}${Math.abs(pct)}%</span></span>
        </button>`;
    }).join('');
  } else {
    const bVal = state.bossRange === 'yesterday'
      ? base.points[base.points.length - 1]
      : base.points.reduce((s, v) => s + v, 0);
    const diff = d.rev - bVal;
    const pct = bVal > 0 ? Math.round((diff / bVal) * 100) : 0;
    const sign = diff >= 0 ? '+' : '−';
    const down = diff < 0 ? ' k63-cmp-val-down' : '';
    cmpHtml = `
      <div class="k63-cmp-chip k63-cmp-chip-on" style="cursor:default;">
        <span><span class="k63-cmp-dash"></span>较${base.short}</span>
        <span class="k63-cmp-val font-mono-num${down}">${sign}${fmt(Math.abs(diff))}<span class="k63-cmp-pct">${sign}${Math.abs(pct)}%</span></span>
      </div>`;
  }

  // 2+3 Channels
  const settleTotal = Math.max(d.wxRev + d.aliRev + d.cashRev + d.groupRev + (d.cardSpend || 0), 1);
  const wxPct = Math.round((d.wxRev / settleTotal) * 100);
  const aliPct = Math.round((d.aliRev / settleTotal) * 100);
  const cashPct = Math.max(4, Math.round((d.cashRev / settleTotal) * 100));
  const grpPct = Math.max(4, Math.round((d.groupRev / settleTotal) * 100));
  const cardPct = Math.max(4, Math.round(((d.cardSpend || 0) / settleTotal) * 100));

  // Recent spark bars
  const r7 = d.recent7 || [];
  const rMax = Math.max(...r7, 1);
  const sparkHtml = r7.map((v, i) => {
    const cls = i === r7.length - 1 ? 'k63-trend-bar k63-trend-hot' : (i >= r7.length - 3 ? 'k63-trend-bar k63-trend-mid' : 'k63-trend-bar');
    return `<span class="${cls}" style="height:${Math.max(3, Math.round((v / rMax) * 11))}px"></span>`;
  }).join('');

  // 实时动态计算团队业绩：酒水实收 + 会员卡充值本金（会员卡消费不计业绩）
  const teamSorted = v63ComputeTeam(d);
  const teamTotal = Math.max(teamSorted.reduce((s, p) => s + p.amt, 0), 1);
  const top3 = teamSorted.slice(0, 3);
  const lead = top3[0] || { name: '阿杰', short: '杰', amt: 0, orders: 0 };
  const second = top3[1];
  const third = top3[2];
  const gapText = second ? ` · 领先 ${fmt(Math.max(0, lead.amt - second.amt))}` : '';
  const railHtml = top3.map((p, i) => `<div class="k63-ratio-s${i + 1}" style="width:${Math.max(8, (p.amt / teamTotal) * 100).toFixed(1)}%"></div>`).join('');
  const runnersHtml = top3.slice(1).map((p, idx) => `
    <div class="k63-tp-cell${idx > 0 ? ' k63-tp-sep' : ''}">
      <span class="k63-runner-wrap">
        <span class="font-mono-num k63-medal-num ${idx === 0 ? 'k63-medal-2' : 'k63-medal-3'}">${idx + 2}</span>
        <span class="k63-runner-name">${p.name}</span>
      </span>
      <span class="font-mono-num k63-runner-amt">${fmt(p.amt)}</span>
    </div>`).join('');

  return `
    <div class="k63-board no-scrollbar">
      <!-- 1. Hero Revenue Dial -->
      <section class="k63-hero">
        <div class="k63-top-row">
          <div class="k63-range-pills">
            ${[{id:'today',l:'今日'},{id:'yesterday',l:'昨日'},{id:'week',l:'本周'},{id:'month',l:'本月'}].map(r => `
              <button onclick="state.bossRange='${r.id}';renderApp()" class="k63-range-pill${state.bossRange===r.id ? ' k63-range-pill-on' : ''}">${r.l}</button>`).join('')}
          </div>
        </div>

        <div class="k63-hero-main">
          <button class="k63-hero-btn" onclick="openV63ReconModal()">
            <div class="k63-hero-kicker"><span>${d.label}营业额</span><span class="text-[#63697B]">›</span></div>
            <div class="k63-hero-fig font-mono-num" id="v63HeroRev"><span class="k63-hero-yen">¥</span>${gross.toLocaleString('en-US')}</div>
          </button>
          <button class="k63-topup-btn" onclick="openMemberSheet('manage', 0, '')">
            <div class="k63-topup-kicker"><span>${d.label}充值</span><span class="text-[#63697B]">›</span></div>
            <div class="k63-topup-val font-mono-num">+${fmt(d.cardTopup || 0)}</div>
          </button>
        </div>

        <div class="k63-subline">
          <div class="k63-submeta font-mono-num" onclick="openV63ReconModal()">
            <span>实收 <span class="text-[#F4F6FA] font-medium">${fmt(d.rev)}</span></span>
            <span class="text-[#63697B]">·</span>
            <span>客单 ${fmt(avg)}</span>
          </div>
          <span class="k63-floating-pill font-mono-num" onclick="switchTab('tables')">未结 ${fmt(floating)}</span>
        </div>

        <!-- 2+3 Architectural Channel Instrument (Optical Spectrum Bar + Kinetic Sheen + 会员消费) -->
        <div class="k63-ch-card" onclick="openV63ReconModal()">
          <div class="k63-ch-spectrum">
            <div class="k63-ch-seg k63-ch-seg-wx" style="width:${wxPct}%"></div>
            <div class="k63-ch-seg k63-ch-seg-ali" style="width:${aliPct}%"></div>
            <div class="k63-ch-seg k63-ch-seg-cash" style="width:${cashPct}%"></div>
            <div class="k63-ch-seg k63-ch-seg-grp" style="width:${grpPct}%"></div>
            <div class="k63-ch-seg k63-ch-seg-card" style="width:${cardPct}%"></div>
          </div>
          <div class="k63-ch-pri">
            <div class="k63-ch-pri-cell">
              <div class="k63-ch-pri-head">
                <span class="k63-ch-label-wrap"><span class="k63-ch-dot k63-ch-dot-wx"></span><span class="k63-ch-pri-name">微信支付</span></span>
                <span class="k63-ch-pri-pct font-mono-num">${wxPct}%</span>
              </div>
              <div class="k63-ch-pri-val font-mono-num">${fmt(d.wxRev)}</div>
              <div class="k63-ch-track"><div class="k63-ch-fill-wx" style="width:${wxPct}%"></div></div>
            </div>
            <div class="k63-ch-pri-cell k63-ch-pri-sep">
              <div class="k63-ch-pri-head">
                <span class="k63-ch-label-wrap"><span class="k63-ch-dot k63-ch-dot-ali"></span><span class="k63-ch-pri-name">支付宝</span></span>
                <span class="k63-ch-pri-pct font-mono-num">${aliPct}%</span>
              </div>
              <div class="k63-ch-pri-val font-mono-num">${fmt(d.aliRev)}</div>
              <div class="k63-ch-track"><div class="k63-ch-fill-ali" style="width:${aliPct}%"></div></div>
            </div>
          </div>
          <div class="k63-ch-sec">
            <div class="k63-ch-sec-cell">
              <span class="k63-ch-label-wrap"><span class="k63-ch-dot k63-ch-dot-cash"></span><span class="k63-ch-sec-name">现金</span></span>
              <span class="k63-ch-sec-val font-mono-num">${fmt(d.cashRev)}</span>
              <div class="k63-ch-mini-track"><div class="k63-ch-mini-fill" style="width:${Math.min(100, cashPct * 3)}%;background:#8B95AC;"></div></div>
            </div>
            <div class="k63-ch-sec-cell k63-ch-pri-sep">
              <span class="k63-ch-label-wrap"><span class="k63-ch-dot k63-ch-dot-grp"></span><span class="k63-ch-sec-name">团购</span></span>
              <span class="k63-ch-sec-val font-mono-num">${fmt(d.groupRev)}</span>
              <div class="k63-ch-mini-track"><div class="k63-ch-mini-fill" style="width:${Math.min(100, grpPct * 3)}%;background:#E55A74;"></div></div>
            </div>
            <div class="k63-ch-sec-cell k63-ch-pri-sep">
              <span class="k63-ch-label-wrap"><span class="k63-ch-dot k63-ch-dot-card"></span><span class="k63-ch-sec-name">会员消费</span></span>
              <span class="k63-ch-sec-val font-mono-num">${fmt(d.cardSpend || 0)}</span>
              <div class="k63-ch-mini-track"><div class="k63-ch-mini-fill" style="width:${Math.min(100, cardPct * 3)}%;background:#EE9560;"></div></div>
            </div>
          </div>
        </div>
      </section>

      <!-- 2. 60fps Optical-Fiber Pulse -->
      <section class="k63-pulse-card">
        <div class="k63-pulse-head">
          <span>实收脉搏</span>
          <span class="k63-pulse-readout k63-pulse-readout-idle font-mono-num" id="v63PulseReadout">按住曲线滑动查实时</span>
        </div>
        <div class="k63-cmp-row">${cmpHtml}</div>
        <div class="k63-canvas-wrap" id="v63PulseWrap">
          <canvas id="v63PulseCanvas" style="width:100%;height:100%;display:block;"></canvas>
          <div class="k63-surge-tag font-mono-num" id="v63SurgeTag">+¥188</div>
        </div>
        <div class="k63-pulse-foot">
          <span><span class="k63-trend-bars">${sparkHtml}</span><span>${d.streakText || ''}</span></span>
          <span class="font-mono-num text-[#9298AA]" id="v63PulseHint">虚线：${base.short}${state.bossRange === 'today' ? '同刻实收' : ''}</span>
        </div>
      </section>

      <!-- 3. Unified Bottom Split Card: 左=存酒到期 | 右=营销业绩 -->
      <div class="k63-board-foot">
        ${(() => {
          const rcInfo = getRecruitBadgeSummary();
          return `
            <button onclick="openRecruitScreen()" class="k63-rc-entry-bar k63-rc-entry-bar-board">
              <span class="flex items-center gap-2 min-w-0">
                ${rcInfo.pending ? '<span class="k63-rc-dot"></span>' : ''}
                <span class="truncate">${rcInfo.pending ? `招客 · ${rcInfo.pending} 位客人点留位，等你安排桌位` : `招客 · 今晚可约 ${rcInfo.todo} 位老客`}</span>
              </span>
              <span class="text-[#9EA6BA] shrink-0">去处理 ›</span>
            </button>`;
        })()}
        <section class="k63-bottom-split">
          ${(() => {
            const groups = groupExpiringLockerGuests();
            const pending = groups.filter(g => !state.lockerRemindedGuests[g.tail] && g.minDays <= 7);
            if (!pending.length) {
              return `<button class="k63-split-left k63-split-left-clear" onclick="openLockerExpiringModal()">
                <div class="k63-split-head"><span>存酒到期</span><span class="text-[#63697B]">›</span></div>
                <div class="k63-wake-big"><span class="k63-wake-num font-mono-num" style="background:none;-webkit-text-fill-color:#D2D8E8;">0</span><span class="k63-wake-unit">位待唤醒</span></div>
                <div class="k63-wake-sub">本周临期已全部跟进</div>
                <div class="k63-wake-cta" style="color:#9298AA;">查看存酒 ›</div>
              </button>`;
            }
            const urgent = pending.filter(g => g.minDays > 0).sort((a, b) => a.minDays - b.minDays);
            const first = urgent[0] || pending[0];
            const shortWine = first.bottles[0].wine.split(' ')[0];
            const dayStr = first.minDays > 0 ? `剩${first.minDays}天` : `已过期`;
            return `<button class="k63-split-left" onclick="openLockerExpiringModal()">
              <div class="k63-split-head">
                <span class="k63-split-title"><span class="k63-risk-dot" style="width:6px;height:6px;display:inline-block;"></span><span>存酒到期</span></span>
                <span class="text-[#F07D92] text-[10.5px]">唤醒 ›</span>
              </div>
              <div class="k63-wake-big">
                <span class="k63-wake-num font-mono-num">${pending.length}</span>
                <span class="k63-wake-unit">位熟客</span>
              </div>
              <div class="k63-wake-sub">${first.guest}《${shortWine}》${dayStr}</div>
            </button>`;
          })()}

          <div class="k63-split-vsep"></div>
          <div class="k63-split-right" onclick="openV63TeamModal()">
            <div class="k63-split-head">
              <span>营销业绩</span>
              <span class="text-[10.5px] text-[#7D8498] whitespace-nowrap">完整排行 ›</span>
            </div>
            <div class="k63-rank-list">
              <div class="k63-rank-row k63-rank-row-1">
                <span class="k63-rank-left">
                  <span class="k63-rank-badge-1 font-mono-num">NO.1</span>
                  <span class="k63-rank-name-1">${lead.name}</span>
                </span>
                <span class="k63-rank-amt-1 font-mono-num">${fmt(lead.amt)}</span>
              </div>
              ${second ? `<div class="k63-rank-row">
                <span class="k63-rank-left">
                  <span class="k63-rank-badge-2 font-mono-num">2</span>
                  <span class="k63-rank-name">${second.name}</span>
                </span>
                <span class="k63-rank-amt font-mono-num">${fmt(second.amt)}</span>
              </div>` : ''}
              ${third ? `<div class="k63-rank-row">
                <span class="k63-rank-left">
                  <span class="k63-rank-badge-3 font-mono-num">3</span>
                  <span class="k63-rank-name">${third.name}</span>
                </span>
                <span class="k63-rank-amt font-mono-num">${fmt(third.amt)}</span>
              </div>` : ''}
            </div>
          </div>
        </section>
      </div>
    </div>`;
}

// ==================== 6.3 Portable Canvas 2D Pulse Engine (MAP: v62/PulseChart.vue) ====================
const v63Pulse = {
  pts: [], baseVals: [], baseShort: '', mainSamples: [], baseSamples: [],
  drawProgress: 0, introStart: 0, scrubRatio: null, scrubbing: false,
  tipSpringY: 0, tipSpringV: 0, surgeWave: 0, surgeActive: false, rafId: null
};
let v63AiTimer = null, v63AiNormTimer = null;

function stopV63BoardLoops() {
  if (v63Pulse.rafId) { cancelAnimationFrame(v63Pulse.rafId); v63Pulse.rafId = null; }
  clearInterval(v63AiTimer); clearTimeout(v63AiNormTimer);
}

function v63SampleSmooth(points, keyY, steps = 26) {
  const out = [];
  if (points.length < 2) return out;
  for (let i = 0; i < points.length - 1; i++) {
    const p0 = points[Math.max(i - 1, 0)], p1 = points[i], p2 = points[i + 1], p3 = points[Math.min(i + 2, points.length - 1)];
    const cp1x = p1.x + (p2.x - p0.x) / 6, cp1y = p1[keyY] + (p2[keyY] - p0[keyY]) / 6;
    const cp2x = p2.x - (p3.x - p1.x) / 6, cp2y = p2[keyY] - (p3[keyY] - p1[keyY]) / 6;
    for (let s = 0; s <= steps; s++) {
      if (i > 0 && s === 0) continue;
      const t = s / steps, mt = 1 - t;
      out.push({
        x: mt*mt*mt*p1.x + 3*mt*mt*t*cp1x + 3*mt*t*t*cp2x + t*t*t*p2.x,
        y: mt*mt*mt*p1[keyY] + 3*mt*mt*t*cp1y + 3*mt*t*t*cp2y + t*t*t*p2[keyY]
      });
    }
  }
  return out;
}

function v63UpdatePulseReadout() {
  const ro = document.getElementById('v63PulseReadout');
  const ht = document.getElementById('v63PulseHint');
  if (!ro || !v63Pulse.pts.length) return;
  if (v63Pulse.scrubRatio === null) {
    ro.textContent = '按住曲线滑动查实时';
    ro.className = 'k63-pulse-readout k63-pulse-readout-idle font-mono-num';
    if (ht) ht.textContent = `虚线：${v63Pulse.baseShort}${state.bossRange === 'today' ? '同刻实收' : ''}`;
    return;
  }
  const pts = v63Pulse.pts, bVals = v63Pulse.baseVals;
  const fIdx = Math.max(0, Math.min(pts.length - 1, v63Pulse.scrubRatio * (pts.length - 1)));
  const i0 = Math.floor(fIdx), i1 = Math.min(pts.length - 1, i0 + 1), frac = fIdx - i0;
  const rev = Math.round(pts[i0].rev + (pts[i1].rev - pts[i0].rev) * frac);
  const bRev = bVals.length === pts.length ? Math.round(bVals[i0] + (bVals[i1] - bVals[i0]) * frac) : null;
  let label = pts[Math.round(fIdx)].t;
  if (state.bossRange === 'today' && pts.length === 5) {
    const m = Math.round(20 * 60 + v63Pulse.scrubRatio * (3 * 60 + 18));
    label = v63Pulse.scrubRatio > 0.97 ? '现在' : `${String(Math.floor(m/60)).padStart(2,'0')}:${String(m%60).padStart(2,'0')}`;
  }
  if (bRev !== null && bRev > 0) {
    const diff = rev - bRev, pct = Math.round((diff / bRev) * 100), sign = diff >= 0 ? '+' : '−';
    ro.textContent = `${label} ${fmt(rev)}（较${v63Pulse.baseShort} ${sign}${fmt(Math.abs(diff))} · ${sign}${Math.abs(pct)}%）`;
    ro.className = 'k63-pulse-readout font-mono-num' + (diff < 0 ? ' k63-pulse-readout-down' : '');
    if (ht) ht.textContent = `${v63Pulse.baseShort}此时 ${fmt(bRev)}`;
  } else {
    ro.textContent = `${label} 实收 ${fmt(rev)}`;
    ro.className = 'k63-pulse-readout font-mono-num';
  }
}

function drawPulse63Frame(now) {
  const canvas = document.getElementById('v63PulseCanvas');
  const wrap = document.getElementById('v63PulseWrap');
  if (!canvas || !wrap) { stopV63BoardLoops(); return; }
  const dpr = window.devicePixelRatio || 2;
  const W = wrap.clientWidth || 325, H = wrap.clientHeight || 118;
  if (canvas.width !== Math.round(W * dpr) || canvas.height !== Math.round(H * dpr)) {
    canvas.width = Math.round(W * dpr); canvas.height = Math.round(H * dpr);
  }
  const ctx = canvas.getContext('2d');
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, W, H);
  const pts = v63Pulse.pts, bVals = v63Pulse.baseVals;
  if (pts.length < 2) return;

  v63Pulse.tipSpringV = (v63Pulse.tipSpringV + (-0.18 * v63Pulse.tipSpringY)) * 0.78;
  v63Pulse.tipSpringY += v63Pulse.tipSpringV;

  const padL = 14, padR = 14, padT = 13, padB = 20;
  const bottomY = H - padB, usableW = W - padL - padR, usableH = H - padT - padB;
  const maxV = Math.max(...pts.map(p => p.rev), ...bVals, 100) * 1.1;

  const cs = pts.map((p, i) => {
    const isLast = i === pts.length - 1;
    const x = padL + (i * usableW) / Math.max(pts.length - 1, 1);
    const y = padT + usableH - (p.rev / maxV) * usableH + (isLast ? v63Pulse.tipSpringY : 0);
    const bRev = bVals[i] != null ? bVals[i] : null;
    const bY = bRev !== null ? padT + usableH - (bRev / maxV) * usableH : null;
    return { x, y, rev: p.rev, t: p.t, baseY: bY };
  });

  const rawP = Math.min(1, Math.max(0, (now - v63Pulse.introStart) / 1000));
  v63Pulse.drawProgress = 1 - Math.pow(1 - rawP, 4);
  const mainSamples = v63SampleSmooth(cs, 'y', 26);
  const hasBase = cs.every(c => c.baseY !== null);
  const baseSamples = hasBase ? v63SampleSmooth(cs, 'baseY', 26) : [];
  v63Pulse.mainSamples = mainSamples; v63Pulse.baseSamples = baseSamples;

  // Swiss Watch Bottom Rail Ticks
  ctx.save();
  ctx.strokeStyle = 'rgba(255,255,255,0.06)'; ctx.lineWidth = 0.65;
  ctx.beginPath(); ctx.moveTo(padL, bottomY); ctx.lineTo(W - padR, bottomY); ctx.stroke();
  for (let i = 0; i <= 32; i++) {
    const tx = padL + (i / 32) * usableW, maj = i % 8 === 0;
    ctx.strokeStyle = maj ? 'rgba(207,214,230,0.16)' : 'rgba(255,255,255,0.05)';
    ctx.beginPath(); ctx.moveTo(tx, bottomY); ctx.lineTo(tx, bottomY - (maj ? 4 : 2)); ctx.stroke();
  }
  ctx.restore();

  const visCount = Math.max(2, Math.floor(mainSamples.length * v63Pulse.drawProgress));
  const visMain = mainSamples.slice(0, visCount), visBase = hasBase ? baseSamples.slice(0, visCount) : [];

  // Delta Ribbon
  if (hasBase && visBase.length === visMain.length) {
    ctx.save(); ctx.beginPath();
    ctx.moveTo(visMain[0].x, visMain[0].y);
    for (let i = 1; i < visMain.length; i++) ctx.lineTo(visMain[i].x, visMain[i].y);
    for (let i = visBase.length - 1; i >= 0; i--) ctx.lineTo(visBase[i].x, visBase[i].y);
    ctx.closePath();
    const lastAhead = visMain[visMain.length - 1].y <= visBase[visBase.length - 1].y;
    const dg = ctx.createLinearGradient(0, padT, 0, bottomY);
    dg.addColorStop(0, lastAhead ? 'rgba(196,37,61,0.22)' : 'rgba(207,214,230,0.12)');
    dg.addColorStop(1, 'rgba(196,37,61,0.02)');
    ctx.fillStyle = dg; ctx.fill(); ctx.restore();
  }

  // Crimson Under-Glow
  ctx.save(); ctx.beginPath();
  ctx.moveTo(visMain[0].x, bottomY);
  visMain.forEach(p => ctx.lineTo(p.x, p.y));
  ctx.lineTo(visMain[visMain.length - 1].x, bottomY); ctx.closePath();
  const ag = ctx.createLinearGradient(0, padT, 0, bottomY);
  ag.addColorStop(0, 'rgba(196,37,61,0.16)'); ag.addColorStop(1, 'rgba(196,37,61,0)');
  ctx.fillStyle = ag; ctx.fill(); ctx.restore();

  // Ghost Baseline Dashed Curve
  if (hasBase && visBase.length > 1) {
    ctx.save(); ctx.setLineDash([2.5, 3.5]); ctx.strokeStyle = 'rgba(207,214,230,0.34)'; ctx.lineWidth = 1.1;
    ctx.beginPath(); ctx.moveTo(visBase[0].x, visBase[0].y);
    for (let i = 1; i < visBase.length; i++) ctx.lineTo(visBase[i].x, visBase[i].y);
    ctx.stroke(); ctx.restore();
  }

  // 3-Layer Optical-Fiber Crimson Curve
  const strokeCurve = () => { ctx.beginPath(); ctx.moveTo(visMain[0].x, visMain[0].y); for (let i = 1; i < visMain.length; i++) ctx.lineTo(visMain[i].x, visMain[i].y); };
  ctx.save(); ctx.lineCap = 'round'; ctx.lineJoin = 'round';
  ctx.strokeStyle = 'rgba(196,37,61,0.24)'; ctx.lineWidth = 6.8; strokeCurve(); ctx.stroke();
  const lg = ctx.createLinearGradient(padL, 0, W - padR, 0);
  lg.addColorStop(0, '#8A1529'); lg.addColorStop(0.55, '#C82841'); lg.addColorStop(1, '#F25E79');
  ctx.strokeStyle = lg; ctx.lineWidth = 2.2; strokeCurve(); ctx.stroke();
  ctx.strokeStyle = 'rgba(255,225,232,0.52)'; ctx.lineWidth = 0.75; strokeCurve(); ctx.stroke();
  ctx.restore();

  // Continuous 60fps Optical-Fiber Comet Streamer (流光动效 along the curve!)
  const cycleMs = 2800;
  const rawC = (now % cycleMs) / cycleMs;
  let arrivalFlare = 0;
  if (v63Pulse.drawProgress > 0.92 && visMain.length > 10 && v63Pulse.scrubRatio === null) {
    // 0.00..0.72: comet travels smoothly left -> right; 0.72..1.00: beacon resonance flare
    if (rawC < 0.74) {
      const u = rawC / 0.74;
      const eased = u < 0.5 ? 2 * u * u : 1 - Math.pow(-2 * u + 2, 2) / 2;
      const headIdx = Math.min(visMain.length - 1, Math.floor(eased * (visMain.length - 1)));
      const tailLen = Math.min(26, headIdx);
      if (tailLen >= 2) {
        ctx.save();
        ctx.lineCap = 'round'; ctx.lineJoin = 'round';
        // Outer plasma glow trail
        for (let k = 0; k < tailLen; k++) {
          const iA = headIdx - tailLen + k;
          const iB = iA + 1;
          const f = (k + 1) / tailLen; // 0 at tail -> 1 at head
          const alpha = f * f;
          ctx.strokeStyle = `rgba(255, 94, 128, ${(alpha * 0.58).toFixed(3)})`;
          ctx.lineWidth = 2 + f * 5.2;
          ctx.beginPath(); ctx.moveTo(visMain[iA].x, visMain[iA].y); ctx.lineTo(visMain[iB].x, visMain[iB].y); ctx.stroke();
          ctx.strokeStyle = `rgba(255, 244, 247, ${(alpha * 0.95).toFixed(3)})`;
          ctx.lineWidth = 0.6 + f * 1.9;
          ctx.beginPath(); ctx.moveTo(visMain[iA].x, visMain[iA].y); ctx.lineTo(visMain[iB].x, visMain[iB].y); ctx.stroke();
        }
        // Luminous comet head spark
        const hp = visMain[headIdx];
        const cg = ctx.createRadialGradient(hp.x, hp.y, 0.5, hp.x, hp.y, 13);
        cg.addColorStop(0, 'rgba(255, 255, 255, 0.95)');
        cg.addColorStop(0.32, 'rgba(255, 118, 148, 0.65)');
        cg.addColorStop(1, 'rgba(196, 37, 61, 0)');
        ctx.fillStyle = cg;
        ctx.beginPath(); ctx.arc(hp.x, hp.y, 13, 0, Math.PI * 2); ctx.fill();
        ctx.fillStyle = '#FFFFFF';
        ctx.beginPath(); ctx.arc(hp.x, hp.y, 2.3, 0, Math.PI * 2); ctx.fill();
        ctx.restore();
      }
      if (u > 0.88) arrivalFlare = (u - 0.88) / 0.12;
    } else {
      arrivalFlare = Math.max(0, 1 - (rawC - 0.74) / 0.26);
    }
  }

  // Live Jewel Beacon at rightmost point (resonates when comet arrives!)
  const last = visMain[visMain.length - 1];
  if (v63Pulse.scrubRatio === null) {
    ctx.save();
    const glowR = 15 + arrivalFlare * 9;
    const bg = ctx.createRadialGradient(last.x, last.y, 1, last.x, last.y, glowR);
    bg.addColorStop(0, `rgba(255,112,142,${(0.48 + arrivalFlare * 0.36).toFixed(3)})`);
    bg.addColorStop(1, 'rgba(196,37,61,0)');
    ctx.fillStyle = bg; ctx.beginPath(); ctx.arc(last.x, last.y, glowR, 0, Math.PI * 2); ctx.fill();
    const rp = ((now + 700) % cycleMs) / cycleMs;
    ctx.strokeStyle = `rgba(255,224,232,${(Math.pow(1 - rp, 1.45) * (0.58 + arrivalFlare * 0.28)).toFixed(3)})`;
    ctx.lineWidth = 0.95; ctx.beginPath(); ctx.arc(last.x, last.y, 4.5 + rp * 14, 0, Math.PI * 2); ctx.stroke();
    ctx.fillStyle = '#FFFFFF'; ctx.strokeStyle = '#E53955'; ctx.lineWidth = 2;
    ctx.beginPath(); ctx.arc(last.x, last.y, 3.6 + arrivalFlare * 0.7, 0, Math.PI * 2); ctx.fill(); ctx.stroke();
    ctx.restore();
  }

  // Surge Shock Ring
  if (v63Pulse.surgeActive) {
    v63Pulse.surgeWave += 0.036;
    if (v63Pulse.surgeWave >= 1) { v63Pulse.surgeActive = false; v63Pulse.surgeWave = 0; }
    else {
      ctx.save();
      ctx.strokeStyle = `rgba(255,240,245,${(Math.pow(1 - v63Pulse.surgeWave, 1.4) * 0.85).toFixed(3)})`;
      ctx.lineWidth = 1.5; ctx.beginPath(); ctx.arc(last.x, last.y, 5 + v63Pulse.surgeWave * 22, 0, Math.PI * 2); ctx.stroke();
      ctx.restore();
    }
  }

  // Laser Scrubbing Crosshair
  if (v63Pulse.scrubRatio !== null && mainSamples.length) {
    const sIdx = Math.min(mainSamples.length - 1, Math.max(0, Math.round(v63Pulse.scrubRatio * (mainSamples.length - 1))));
    const mp = mainSamples[sIdx], bp = hasBase && baseSamples[sIdx] ? baseSamples[sIdx] : null;
    ctx.save();
    ctx.strokeStyle = 'rgba(229,232,240,0.38)'; ctx.lineWidth = 0.9;
    ctx.beginPath(); ctx.moveTo(mp.x, padT - 3); ctx.lineTo(mp.x, bottomY); ctx.stroke();
    if (bp) {
      ctx.strokeStyle = mp.y <= bp.y ? 'rgba(255,118,142,0.85)' : 'rgba(207,214,230,0.65)';
      ctx.lineWidth = 2; ctx.beginPath(); ctx.moveTo(mp.x, mp.y); ctx.lineTo(bp.x, bp.y); ctx.stroke();
      ctx.fillStyle = '#CFD6E6'; ctx.beginPath(); ctx.arc(bp.x, bp.y, 2.6, 0, Math.PI * 2); ctx.fill();
    }
    ctx.fillStyle = '#FFFFFF'; ctx.strokeStyle = '#C4253D'; ctx.lineWidth = 2.1;
    ctx.beginPath(); ctx.arc(mp.x, mp.y, 4.4, 0, Math.PI * 2); ctx.fill(); ctx.stroke();
    ctx.restore();
  }

  // X-axis Labels
  cs.forEach((c, i) => {
    const isLast = i === cs.length - 1;
    ctx.font = `${isLast ? '500' : '400'} 9.5px Outfit, -apple-system, sans-serif`;
    ctx.fillStyle = isLast ? '#CFD6E6' : '#63687A';
    ctx.textAlign = 'center';
    ctx.fillText(c.t, c.x, H - 5);
  });
}

// ==================== 5B. 「招客」 Sub-Screen & Full-Screen Darkroom Invitation (3-Cut Final) ====================
// Boss + Claude + Opus 5.5 + Gemini 2026-12-12 Final 3 Cuts:
// 1) Unified Copy + Full-Screen Photo Invitation: Share card says "阿杰：今晚在店，过来坐坐？" (no seat/booth/wine/tail promise);
//    Guest landing page is edge-to-edge full-screen bar photo (no card-in-card, no private wine brand/tail on 1st screen),
//    tapping "我想今晚去，帮我留位" opens time/guests + explicit "留位结果通知" subscription.
// 2) Honest Progress Tabs: 该叫 / 已发 / 要处理 (strictly matching items per tab), no unverified ¥18,600 big number,
//    no CRM/demo jargon ("公海"->"未分配", "分桌"->"安排桌位", zero "模拟留位" leaked into UI).
// 3) Single Crimson Rule + Restored Bottom Nav: Boss 4-Tab / Staff 3-Tab; Recruit enters cleanly from Dashboard & Tables strip.

const V63_BAR_COVER_URI = "__POSTER_BG_URI__";

function ensureRecruitState() {
  if (!state.recruit) {
    state.recruit = {
      subTab: 'todo',         // todo (该叫) | sent (已发) | pending (要处理)
      scope: 'all',           // Boss only: all (全店) | mine (我的)
      coldNight: false,
      coldPerkOn: true,
      currentStaff: '阿杰',
      expandedId: null,
      activeGuestId: 'rc1',
      publicMode: false,
      guests: [
        {
          id: 'rc1',
          type: 'wine',
          name: '陈先生',
          tail: '8801',
          owner: '阿杰',
          factLine: '存酒麦卡伦 · 周五到期',
          headline: '柜里还留着你的酒，今晚过来坐坐',
          whisper: '桂花尼格罗尼 · 白桃乌龙 · 现调供应',
          copyIdx: 0,
          copies: [
            '陈哥，今晚我在店，柜里还留着你的酒，过来坐坐？',
            '陈哥今晚有空吗，我在吧台，过来喝两杯？'
          ],
          status: 'todo',     // todo | sent | pending | booked
          sentAt: '',
          sentBy: '',
          reqTime: '',
          reqGuests: 0,
          bookedTable: '',
          subscribed: false,
          notifySub: false
        },
        {
          id: 'rc2',
          type: 'card',
          name: '林小姐',
          tail: '3392',
          owner: '阿杰',
          factLine: '会员卡余额 ¥1,860 · 18天没来',
          headline: '今晚有空的话，过来喝两杯',
          whisper: '桂花尼格罗尼 · 白桃乌龙 · 现调供应',
          copyIdx: 0,
          copies: [
            '林小姐好久没来了，今晚我在店，过来喝两杯？',
            '林小姐今晚有空吗，过来坐一会儿？'
          ],
          status: 'todo',
          sentAt: '',
          sentBy: '',
          reqTime: '',
          reqGuests: 0,
          bookedTable: '',
          subscribed: false,
          notifySub: false
        },
        {
          id: 'rc3',
          type: 'regular',
          name: '苏小姐',
          tail: '7219',
          owner: '阿杰',
          factLine: '口味小抄 · 桂花尼格罗尼少糖',
          headline: '阿杰今晚在吧台，过来喝两杯',
          whisper: '上次那杯 · 桂花尼格罗尼（少糖）',
          copyIdx: 0,
          copies: [
            '苏小姐，我今晚在吧台，过来喝杯少糖桂花尼格罗尼？',
            '苏小姐今晚有空吗，过来坐坐？'
          ],
          status: 'todo',
          sentAt: '',
          sentBy: '',
          reqTime: '',
          reqGuests: 0,
          bookedTable: '',
          subscribed: false,
          notifySub: false
        },
        {
          id: 'rc4',
          type: 'group',
          name: '周总',
          tail: '6104',
          owner: '未分配',
          factLine: '包厢常客 · 适合 4–8 人',
          headline: '今晚约上朋友，过来坐坐',
          whisper: '单麦现货 · 独立包厢可约',
          copyIdx: 0,
          copies: [
            '周总好久不见，今晚在店，约朋友过来坐坐？',
            '周总今晚有局吗，带朋友过来喝两杯？'
          ],
          status: 'todo',
          sentAt: '',
          sentBy: '',
          reqTime: '',
          reqGuests: 0,
          bookedTable: '',
          subscribed: false,
          notifySub: false
        },
        {
          id: 'rc5',
          type: 'regular',
          name: '陆小姐',
          tail: '1748',
          owner: '阿杰',
          factLine: '21:30 · 3人 · 已订结果通知',
          headline: '阿杰今晚在吧台，过来喝两杯',
          whisper: '白桃乌龙 · 桂花尼格罗尼',
          copyIdx: 0,
          copies: ['陆小姐，今晚在店，过来坐坐？'],
          status: 'pending',
          sentAt: '19:40',
          sentBy: '阿杰',
          reqTime: '21:30',
          reqGuests: 3,
          bookedTable: '',
          subscribed: false,
          notifySub: true
        },
        {
          id: 'rc6',
          type: 'wine',
          name: '赵先生',
          tail: '4209',
          owner: '林夕',
          factLine: '19:50 已发微信 · 等客人点开',
          headline: '柜里还留着你的酒，今晚过来坐坐',
          whisper: '百富 14 年 · 单麦现货',
          copyIdx: 0,
          copies: ['赵哥，今晚在店，过来坐坐？'],
          status: 'sent',
          sentAt: '19:50',
          sentBy: '林夕',
          reqTime: '',
          reqGuests: 0,
          bookedTable: '',
          subscribed: false,
          notifySub: false
        }
      ]
    };
  }
  return state.recruit;
}

function getRecruitVisibleGuests() {
  const rc = ensureRecruitState();
  const isStaff = state.role === 'staff';
  return rc.guests.filter(g => {
    if (isStaff) return g.owner === rc.currentStaff || g.owner === '未分配';
    if (rc.scope === 'mine') return g.owner === rc.currentStaff || g.owner === '未分配';
    return true;
  });
}

function getRecruitBadgeSummary() {
  const vis = getRecruitVisibleGuests();
  return {
    todo: vis.filter(g => g.status === 'todo').length,
    sent: vis.filter(g => g.status === 'sent' || g.status === 'booked').length,
    pending: vis.filter(g => g.status === 'pending').length
  };
}

function openRecruitScreen(tab) {
  const rc = ensureRecruitState();
  if (tab) rc.subTab = tab;
  if (state.role === 'guest') state.role = 'boss';
  state.subScreen = 'recruit';
  closeOverlay();
  renderApp();
}

function closeRecruitScreen() {
  state.subScreen = null;
  closeOverlay();
  renderApp();
}

function openGuestInviteScreen(id, isPublic) {
  const rc = ensureRecruitState();
  rc.activeGuestId = id || rc.activeGuestId || 'rc1';
  rc.publicMode = !!isPublic;
  state.subScreen = 'guest_invite';
  closeOverlay();
  renderApp();
}

function getRecruitCopy(g) {
  const rc = ensureRecruitState();
  const base = g.copies[g.copyIdx % g.copies.length] || '';
  if (rc.coldNight && rc.coldPerkOn) {
    return base + ' 22点前招牌 8 折';
  }
  return base;
}

function setRecruitSubTab(tab) {
  const rc = ensureRecruitState();
  rc.subTab = tab;
  rc.expandedId = null;
  renderApp();
}

function toggleRecruitScope() {
  const rc = ensureRecruitState();
  rc.scope = rc.scope === 'all' ? 'mine' : 'all';
  renderApp();
}

function toggleRecruitColdNight() {
  const rc = ensureRecruitState();
  rc.coldNight = !rc.coldNight;
  renderApp();
  showToast(rc.coldNight ? '已切冷场态（邀请页自动带 22点前 8 折，不露店里人少）' : '已切回正常');
}

function toggleRecruitColdPerk() {
  const rc = ensureRecruitState();
  rc.coldPerkOn = !rc.coldPerkOn;
  renderApp();
}

function toggleRecruitExpand(id) {
  const rc = ensureRecruitState();
  rc.expandedId = (rc.expandedId === id ? null : id);
  renderApp();
}

function cycleRecruitCopy(id) {
  const rc = ensureRecruitState();
  const g = rc.guests.find(x => x.id === id);
  if (!g) return;
  g.copyIdx = (g.copyIdx + 1) % g.copies.length;
  renderApp();
}

function copyRecruitText(id) {
  const rc = ensureRecruitState();
  const g = rc.guests.find(x => x.id === id);
  if (!g) return;
  if (navigator.clipboard && navigator.clipboard.writeText) {
    navigator.clipboard.writeText(getRecruitCopy(g)).catch(() => {});
  }
  showToast(`已复制，去微信发给${g.name}`);
}

function openRecruitWeChatShareModal(id) {
  const rc = ensureRecruitState();
  const g = rc.guests.find(x => x.id === id) || rc.guests[0];
  if (!g) return;
  const sender = state.role === 'staff' ? rc.currentStaff : (g.owner === '未分配' ? rc.currentStaff : g.owner);
  // 统一口径：不承诺已留位、不写卡座/桌号、不露存酒/尾号
  const cardTitle = `${sender}：今晚在店，过来坐坐？`;
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/84 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
        <div class="flex items-center justify-between">
          <div class="text-sm font-semibold text-[#F4F6FA]">发给微信好友</div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>

        <!-- WeChat 5:4 Photo Card Preview (Zero Seat Promise, Zero Privacy Leak) -->
        <div class="k63-wx-card">
          <div class="p-3 pb-2.5 space-y-1.5">
            <div class="flex items-center gap-2">
              <span class="k63-rc-mini-logo font-mono-num">1K</span>
              <span class="text-[11px] text-[#9EA6BA]">${state.shopName || '夜航船酒馆'}</span>
            </div>
            <div class="text-[14px] font-medium text-[#F4F6FA]">${cardTitle}</div>
          </div>
          <div class="k63-wx-cover-wrap">
            ${V63_BAR_COVER_URI ? `<img src="${V63_BAR_COVER_URI}" alt="" class="k63-wx-cover-img" />` : ''}
            <div class="k63-wx-cover-scrim"></div>
            <div class="k63-wx-cover-cap">${state.shopName || '夜航船酒馆'} · 今晚营业</div>
          </div>
          <div class="px-3 py-2 text-[10px] text-[#6E758A]">微信小程序</div>
        </div>

        <!-- Honest WeChat Native Forward CTA (No Fake 1-Click Direct Send) -->
        <div class="space-y-2">
          <button onclick="confirmRecruitSendCard('${g.id}')" class="w-full py-3.5 rounded-full btn-vapor text-[13.5px] font-medium">去微信选好友发给 ${g.name}</button>
          <div class="text-[11px] text-[#7E869C] text-center">点完弹出微信好友列表，点选 ${g.name} 即可发出</div>
        </div>

        <div class="flex items-center justify-between pt-1">
          <button onclick="openGuestInviteScreen('${g.id}',false)" class="k63-rc-link">预览客人打开页 ›</button>
          <button onclick="closeOverlay();copyRecruitText('${g.id}')" class="k63-rc-link">没加微信？复制文字</button>
        </div>
      </div>
    </div>`);
}

function confirmRecruitSendCard(id) {
  const rc = ensureRecruitState();
  const g = rc.guests.find(x => x.id === id);
  if (!g) return;
  const sender = state.role === 'staff' ? rc.currentStaff : (g.owner === '未分配' ? rc.currentStaff : g.owner);
  g.status = 'sent';
  g.sentAt = '刚刚';
  g.sentBy = sender;
  g.factLine = '刚刚已发微信 · 等客人点开';
  if (g.owner === '未分配') g.owner = sender;
  closeOverlay();
  rc.subTab = 'sent';
  renderApp();
  showToast(`已发出邀请给 ${g.name}`);
}

const guestReqSheetUi = { time: '21:30', guests: 2, showLater: false, laterDay: '' };

function openGuestSeatRequestSheet(id) {
  const rc = ensureRecruitState();
  const g = rc.guests.find(x => x.id === id) || rc.guests[0];
  if (!g) return;
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/78 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
        <div class="flex items-center justify-between">
          <div class="text-sm font-semibold text-[#F4F6FA]">帮我留个位</div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>

        <div class="space-y-2">
          <div class="text-[11px] text-[#8A92A8]">大概几点到</div>
          <div class="flex gap-2 font-mono-num">
            ${['20:30','21:30','22:30','到了再说'].map(tm => `
              <button onclick="guestReqSheetUi.time='${tm}';openGuestSeatRequestSheet('${g.id}')" class="k63-inv-pill ${guestReqSheetUi.time===tm ? 'k63-inv-pill-on' : ''}">${tm}</button>
            `).join('')}
          </div>
        </div>

        <div class="space-y-2">
          <div class="text-[11px] text-[#8A92A8]">几个人</div>
          <div class="flex gap-2 font-mono-num">
            ${[2,4,6].map(n => `
              <button onclick="guestReqSheetUi.guests=${n};openGuestSeatRequestSheet('${g.id}')" class="k63-inv-pill ${guestReqSheetUi.guests===n ? 'k63-inv-pill-on' : ''}">${n} 人</button>
            `).join('')}
          </div>
        </div>

        <div class="space-y-2 pt-1">
          <button onclick="submitGuestSeatRequest('${g.id}')" class="w-full py-3.5 rounded-full btn-vapor text-[13.5px] font-medium">提交留位，安排好微信通知我</button>
          <div class="text-[10.5px] text-[#7F879D] text-center">提交时会请求一次「留位结果通知」，店里确认桌位后发你</div>
        </div>
      </div>
    </div>`);
}

function submitGuestSeatRequest(id) {
  const rc = ensureRecruitState();
  const g = rc.guests.find(x => x.id === id);
  if (!g) return;
  const sender = g.sentBy || (g.owner === '未分配' ? rc.currentStaff : g.owner);
  g.status = 'pending';
  g.sentAt = g.sentAt || '刚刚';
  g.sentBy = sender;
  g.reqTime = guestReqSheetUi.time;
  g.reqGuests = guestReqSheetUi.guests;
  g.notifySub = true;
  g.factLine = `${g.reqTime} · ${g.reqGuests}人 · 已订结果通知`;
  closeOverlay();
  renderApp();
  showToast(`已通知${sender}安排座位，确认后微信发你`);
}

function tapGuestWineSub(id) {
  const rc = ensureRecruitState();
  const g = rc.guests.find(x => x.id === id);
  if (!g) return;
  g.subscribed = true;
  renderApp();
  showToast('已开启一次存酒到期提醒');
}

function openAssignRecruitTableSheet(id) {
  const rc = ensureRecruitState();
  const g = rc.guests.find(x => x.id === id);
  if (!g) return;
  const freeTables = ['A1', 'A3', 'T1', 'V1'];
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/82 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
        <div class="flex items-center justify-between">
          <div>
            <div class="text-sm font-semibold text-[#F4F6FA]">给 ${g.name} 安排桌位</div>
            <div class="text-[11px] text-[#8E95A8] mt-0.5">${g.reqTime} · ${g.reqGuests}人 · 选完会发「留位结果通知」给客人</div>
          </div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        <div class="grid grid-cols-4 gap-2 font-mono-num">
          ${freeTables.map(tid => `
            <button onclick="confirmAssignRecruitTable('${g.id}','${tid}')" class="py-3 rounded-2xl bg-white/[0.05] hover:bg-white/[0.12] border border-white/[0.11] text-sm font-semibold text-[#F4F6FA]">${tid}</button>
          `).join('')}
        </div>
      </div>
    </div>`);
}

function confirmAssignRecruitTable(id, tid) {
  const rc = ensureRecruitState();
  const g = rc.guests.find(x => x.id === id);
  if (!g) return;
  g.status = 'booked';
  g.bookedTable = tid;
  g.factLine = `已安排 ${tid} · ${g.reqTime} · ${g.reqGuests}人`;
  closeOverlay();
  rc.subTab = 'sent';
  renderApp();
  showToast(`已为 ${g.name} 安排 ${tid}，已向客人发送微信留位通知`);
}

/* True Full-Screen Edge-to-Edge Darkroom Guest Invitation (ZERO Card-in-Card, ZERO Capsule Collision) */
function renderGuestInviteScreen() {
  const rc = ensureRecruitState();
  const g = rc.guests.find(x => x.id === rc.activeGuestId) || rc.guests[0];
  const pub = rc.publicMode;
  const sender = g.sentBy || (g.owner === '未分配' ? rc.currentStaff : g.owner);
  const perkOn = rc.coldNight && rc.coldPerkOn;

  const headline = pub ? '今晚一起喝一杯' : g.headline;
  const whisper = perkOn
    ? `22点前招牌 8 折 · ${g.whisper.split('·')[0].trim()}`
    : (pub ? '桂花尼格罗尼 · 白桃乌龙 · 现调供应' : g.whisper);
  const isRequested = !pub && (g.status === 'pending' || g.status === 'booked');

  return `
    <div class="k63-inv-full fade-in">
      <!-- Edge-to-Edge Moody Darkroom Bar Photo -->
      <div class="k63-inv-bg-wrap">
        ${V63_BAR_COVER_URI ? `<img src="${V63_BAR_COVER_URI}" alt="" class="k63-inv-bg-img" />` : ''}
        <div class="k63-inv-bg-scrim"></div>
      </div>

      <!-- Top Row: 0px Aligned with WeChat Capsule -->
      <div class="k63-inv-full-top">
        <button onclick="openRecruitScreen()" class="k63-rc-back" title="返回">‹</button>
        <span class="font-serif-bar text-[17px] text-[#F4F6FA] tracking-wide">${state.shopName || '夜航船酒馆'}</span>
      </div>

      <!-- Bottom Immersive Content (Zero Clutter, Zero Form Wall on First Glance) -->
      <div class="k63-inv-full-body">
        <div class="k63-inv-live-line">
          <span class="k63-rc-dot"></span>
          <span>${sender}今晚在店</span>
        </div>

        <div class="k63-inv-headline">${headline}</div>
        <div class="k63-inv-whisper">${whisper}</div>

        ${isRequested ? `
          <div class="k63-mt-6 p-4 rounded-2xl k63-inv-ok-box text-center space-y-1">
            <div class="text-[14px] font-semibold text-[#B9F4CE]">${g.status === 'booked' ? `已帮你留好 ${g.bookedTable}` : `已收到，${sender}马上帮你安排`}</div>
            <div class="text-[11.5px] text-[#9EB8AA]">${g.status === 'booked' ? `今晚 ${g.reqTime} · ${g.reqGuests}人` : `${g.reqTime} · ${g.reqGuests}人 · 安排好微信通知你`}</div>
          </div>
        ` : `
          <button onclick="openGuestSeatRequestSheet('${g.id}')" class="w-full py-3.5 rounded-full btn-vapor text-[14px] font-medium k63-mt-6">我想今晚去，帮我留位</button>
        `}

        ${guestReqSheetUi.showLater ? `
          <div class="flex gap-2 k63-mt-3 fade-in">
            <button onclick="guestReqSheetUi.laterDay='周五';guestReqSheetUi.showLater=false;renderApp();showToast('已记下周五再约')" class="k63-inv-pill">约周五</button>
            <button onclick="guestReqSheetUi.laterDay='周六';guestReqSheetUi.showLater=false;renderApp();showToast('已记下周六再约')" class="k63-inv-pill">约周六</button>
          </div>
        ` : ''}

        <div class="k63-inv-foot-links">
          <button onclick="openGuestInviteScreen('${g.id}',${!pub})" class="k63-inv-foot-btn">${pub ? '看我的邀请' : '叫朋友一起'}</button>
          <span class="k63-inv-foot-sep">·</span>
          <button onclick="guestReqSheetUi.showLater=!guestReqSheetUi.showLater;renderApp()" class="k63-inv-foot-btn">${guestReqSheetUi.laterDay ? `已约${guestReqSheetUi.laterDay}` : '改天'}</button>
          ${(!pub && g.type === 'wine') ? `
            <span class="k63-inv-foot-sep">·</span>
            <button onclick="tapGuestWineSub('${g.id}')" class="k63-inv-foot-btn ${g.subscribed ? 'k63-inv-foot-btn-on' : ''}">${g.subscribed ? '已开提醒' : '到期提醒我'}</button>
          ` : ''}
        </div>
      </div>
    </div>`;
}

function renderRecruitTodoRow(g, isFirst) {
  const rc = ensureRecruitState();
  const isBoss = state.role === 'boss';
  const expanded = rc.expandedId === g.id;
  const ownerBadge = g.owner === '未分配'
    ? `<span class="k63-rc-owner">未分配</span>`
    : (isBoss ? `<span class="k63-rc-owner">${g.owner}</span>` : '');

  return `
    <div class="k63-rc-item">
      <div onclick="toggleRecruitExpand('${g.id}')" class="k63-rc-row">
        <div class="min-w-0 flex-1">
          <div class="flex items-center">
            <span class="k63-rc-name">${g.name}</span>
            ${ownerBadge}
          </div>
          <div class="k63-rc-fact">${g.factLine}</div>
        </div>
        <button onclick="event.stopPropagation();openRecruitWeChatShareModal('${g.id}')" class="${isFirst ? 'k63-rc-btn-pri' : 'k63-rc-btn-silver'}">发邀请</button>
      </div>
      ${expanded ? `
        <div class="k63-rc-expand fade-in">
          <div class="k63-rc-quote">${getRecruitCopy(g)}</div>
          <div class="k63-rc-links">
            <button onclick="openGuestInviteScreen('${g.id}',false)" class="k63-rc-link">看客人打开页</button>
            <button onclick="cycleRecruitCopy('${g.id}')" class="k63-rc-link">换一句</button>
            <button onclick="copyRecruitText('${g.id}')" class="k63-rc-link">复制文字</button>
          </div>
        </div>
      ` : ''}
    </div>`;
}

function renderRecruitSentRow(g) {
  const isBooked = g.status === 'booked';
  return `
    <div class="k63-rc-item">
      <div onclick="openGuestInviteScreen('${g.id}',false)" class="k63-rc-row">
        <div class="min-w-0 flex-1">
          <div class="flex items-center">
            <span class="k63-rc-name">${g.name}</span>
            <span class="k63-rc-owner">${g.sentBy || g.owner}</span>
          </div>
          <div class="k63-rc-fact font-mono-num">${g.factLine}</div>
        </div>
        ${isBooked
          ? `<span class="k63-rc-status-booked font-mono-num">已留 ${g.bookedTable}</span>`
          : `<span class="k63-rc-status-wait">等点开</span>`}
      </div>
    </div>`;
}

function renderRecruitPendingRow(g) {
  return `
    <div class="k63-rc-item">
      <div class="k63-rc-row">
        <div class="min-w-0 flex-1">
          <div class="flex items-center">
            <span class="k63-rc-name">${g.name}</span>
            <span class="k63-rc-owner">${g.sentBy || g.owner}</span>
          </div>
          <div class="k63-rc-fact font-mono-num">${g.factLine}</div>
        </div>
        <button onclick="openAssignRecruitTableSheet('${g.id}')" class="k63-rc-btn-pri">安排桌位</button>
      </div>
    </div>`;
}

function renderRecruitView() {
  const rc = ensureRecruitState();
  const isStaff = state.role === 'staff';
  const visible = getRecruitVisibleGuests();
  const todoList = visible.filter(g => g.status === 'todo');
  const sentList = visible.filter(g => g.status === 'sent' || g.status === 'booked');
  const pendingList = visible.filter(g => g.status === 'pending');
  const bookedCnt = visible.filter(g => g.status === 'booked').length;
  const totalSent = sentList.length + pendingList.length;

  return `
    <div class="k63-rc-shell fade-in">
      <!-- Topbar: Back + 3 Clean Progress Tabs (Platinum Underline, Zero Red Clutter) -->
      <div class="k63-rc-topbar">
        <div class="flex items-center gap-2.5 min-w-0">
          <button onclick="closeRecruitScreen()" class="k63-rc-back">‹</button>
          <div class="k63-rc-tabs">
            <button onclick="setRecruitSubTab('todo')" class="k63-rc-tab ${rc.subTab==='todo' ? 'k63-rc-tab-on' : ''}">
              <span>该叫</span><span class="k63-rc-tab-cnt font-mono-num">${todoList.length}</span>
            </button>
            <button onclick="setRecruitSubTab('sent')" class="k63-rc-tab ${rc.subTab==='sent' ? 'k63-rc-tab-on' : ''}">
              <span>已发</span><span class="k63-rc-tab-cnt font-mono-num">${sentList.length}</span>
            </button>
            <button onclick="setRecruitSubTab('pending')" class="k63-rc-tab ${rc.subTab==='pending' ? 'k63-rc-tab-on' : ''}">
              <span>要处理</span><span class="k63-rc-tab-cnt font-mono-num">${pendingList.length}</span>
            </button>
          </div>
        </div>
        ${!isStaff ? `
          <button onclick="toggleRecruitScope()" class="k63-rc-scope">${rc.scope==='all' ? '全店 ▾' : '我的 ▾'}</button>
        ` : `<span class="k63-rc-scope" style="cursor:default;">${rc.currentStaff}</span>`}
      </div>

      <!-- Main Scroll Body -->
      <div class="k63-rc-scroll no-scrollbar">
        <!-- Honest Factual Progress Bar (No Unverified Big Revenue Number) -->
        <div class="k63-rc-summary">
          <span class="k63-rc-summary-txt font-mono-num">今晚已发 ${totalSent} · 已安排 ${bookedCnt}</span>
          <button onclick="toggleRecruitColdNight()" class="k63-rc-cold-toggle ${rc.coldNight ? 'k63-rc-cold-toggle-on' : ''}">
            ${rc.coldNight ? '冷场中' : '冷场'}
          </button>
        </div>

        ${rc.coldNight ? `
          <div class="k63-rc-rescue fade-in">
            <span class="text-[12px] text-[#E5E8F0]">今晚比上周五少 40%</span>
            <button onclick="toggleRecruitColdPerk()" class="k63-rc-rescue-btn ${rc.coldPerkOn ? 'k63-rc-rescue-btn-on' : ''}">
              ${rc.coldPerkOn ? '22点前 8 折' : '+ 时段优惠'}
            </button>
          </div>
        ` : ''}

        ${rc.subTab === 'todo' ? (
          todoList.length ? `
            <div class="k63-rc-list">
              ${todoList.map((g, i) => renderRecruitTodoRow(g, i === 0)).join('')}
            </div>
          ` : `
            <div class="k63-rc-done">
              <div class="text-[14px] font-medium text-[#F4F6FA]">今晚名单都发完了</div>
              <button onclick="setRecruitSubTab('sent')" class="k63-rc-btn-ghost">看已发进度 ›</button>
            </div>
          `
        ) : rc.subTab === 'sent' ? (
          sentList.length ? `
            <div class="k63-rc-list">
              ${sentList.map(g => renderRecruitSentRow(g)).join('')}
            </div>
          ` : `<div class="k63-rc-done"><div class="text-[13px] text-[#8E95A8]">还没有发出的邀请</div></div>`
        ) : (
          pendingList.length ? `
            <div class="k63-rc-list">
              ${pendingList.map(g => renderRecruitPendingRow(g)).join('')}
            </div>
          ` : `<div class="k63-rc-done"><div class="text-[13px] text-[#8E95A8]">目前没有要处理的留位</div></div>`
        )}
      </div>
    </div>`;
}

function mountV63BoardInteractive() {
  const d = state.dashboardData[state.bossRange];
  const base = v63ActiveBaseline(d);
  v63Pulse.pts = d.points;
  v63Pulse.baseVals = base ? base.points : [];
  v63Pulse.baseShort = base ? base.short : '';
  v63Pulse.scrubRatio = null;
  const settled = new URLSearchParams(location.search).get('settled') === '1';
  v63Pulse.introStart = settled ? performance.now() - 5000 : performance.now();
  v63Pulse.drawProgress = settled ? 1 : 0;
  v63UpdatePulseReadout();

  const wrapEl = document.getElementById('v63PulseWrap');
  if (wrapEl) {
    const scrubAt = (cx) => {
      const r = wrapEl.getBoundingClientRect();
      v63Pulse.scrubRatio = Math.max(0, Math.min(1, (cx - r.left - 14) / Math.max(r.width - 28, 1)));
      v63UpdatePulseReadout();
    };
    wrapEl.onpointerdown = (e) => { v63Pulse.scrubbing = true; scrubAt(e.clientX); };
    window.onpointermove = (e) => { if (v63Pulse.scrubbing) scrubAt(e.clientX); };
    window.onpointerup = () => { if (v63Pulse.scrubbing) { v63Pulse.scrubbing = false; v63Pulse.scrubRatio = null; v63UpdatePulseReadout(); } };
  }
  const tick = (now) => {
    if (!document.getElementById('v63PulseCanvas')) { v63Pulse.rafId = null; return; }
    drawPulse63Frame(now);
    v63Pulse.rafId = requestAnimationFrame(tick);
  };
  v63Pulse.rafId = requestAnimationFrame(tick);
}

function simulateV63LiveOrder() {
  if (state.role !== 'boss' || state.tab !== 'dashboard') {
    state.role = 'boss'; state.tab = 'dashboard'; state.subScreen = null; updateStudioRoleBtns();
  }
  state.bossRange = 'today';
  adjustRevenue('wx', 188, 1);
  // 实时同步写入林夕（A3 负责员工）动态账单，排行榜与明细立即跳动
  const lx = (state.dashboardData.today.team || []).find(x => x.name === '林夕');
  if (lx) {
    lx.bills = lx.bills || [];
    lx.bills.unshift({ kind: 'order', table: 'A3', time: '刚刚', pay: '微信', qr: true, amt: 188, salesAmt: 188, diffNote: '', summary: '客人扫码加单 · 烟熏教父×2' });
  }
  v63Pulse.tipSpringV = -3.8; v63Pulse.surgeActive = true; v63Pulse.surgeWave = 0;
  renderApp();
  v63Pulse.introStart = performance.now() - 5000;
  const tag = document.getElementById('v63SurgeTag');
  if (tag) { tag.classList.add('k63-surge-pop'); setTimeout(() => tag.classList.remove('k63-surge-pop'), 1500); }
  showToast('A3 客人微信扫码已付 +¥188 · 看板/脉搏/林夕业绩与明细已实时联动');
}

function openV63ReconModal() {
  const d = state.dashboardData[state.bossRange];
  const gross = d.rev + (d.gift || 0) + (d.disc || 0) + (d.cardSpend || 0);
  const giftPct = gross ? (((d.gift || 0) / gross) * 100).toFixed(1) : '0.0';
  const unpaidCredit = state.creditTabs.filter(c => !c.settled).reduce((s, c) => s + c.amt, 0);
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 flex flex-col justify-between" style="min-height:66%;">
        <div class="space-y-4">
        <div class="flex items-center justify-between">
          <div>
            <div class="text-sm font-semibold text-[#F4F6FA]">${d.label}营业额与实收对账</div>
            <div class="text-[11px] text-[#9298AA] mt-0.5">折前出品总价减赠送、优惠与扣卡，等于四渠道落袋实收</div>
          </div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        <div class="rounded-2xl bg-white/[0.025] border border-white/[0.08] divide-y divide-white/[0.07] text-xs">
          <div class="p-3.5 flex justify-between items-center">
            <div><div class="text-[#D2D8E8]">营业额（折前出品总价）</div><div class="text-[10px] text-[#63697B] mt-0.5">已结账单全部出品原价（含赠送原价）</div></div>
            <span class="font-mono-num text-sm font-medium text-[#F4F6FA]">${fmt(gross)}</span>
          </div>
          <div class="p-3.5 flex justify-between items-center">
            <div><div class="text-[#D2D8E8]">− 赠酒（例送与客情招待）</div><div class="text-[10px] text-[#63697B] mt-0.5">共赠 ${d.giftCnt || 2} 笔 · 占营业额 ${giftPct}%</div></div>
            <span class="font-mono-num text-sm font-medium text-[#E5687D]">−${fmt(d.gift || 0)}</span>
          </div>
          <div class="p-3.5 flex justify-between items-center">
            <div><div class="text-[#D2D8E8]">− 优惠让利</div><div class="text-[10px] text-[#63697B] mt-0.5">整单折扣、减免、抹零及团购差价</div></div>
            <span class="font-mono-num text-sm font-medium text-[#E5687D]">−${fmt(d.disc || 0)}</span>
          </div>
          <div class="p-3.5 flex justify-between items-center">
            <div><div class="text-[#D2D8E8]">− 会员扣卡消费</div><div class="text-[10px] text-[#63697B] mt-0.5">消耗既有卡余额，非今夜新收渠道款</div></div>
            <span class="font-mono-num text-sm font-medium text-[#E5687D]">−${fmt(d.cardSpend || 0)}</span>
          </div>
          <div class="p-3.5 flex justify-between items-center bg-white/[0.03]">
            <div><div class="text-[#F4F6FA] font-medium">= 实收（四渠道落袋）</div><div class="text-[10px] text-[#9298AA] font-mono-num mt-0.5">微信 ${fmt(d.wxRev)} · 支付宝 ${fmt(d.aliRev)} · 现金 ${fmt(d.cashRev)} · 团购 ${fmt(d.groupRev)}</div></div>
            <span class="font-mono-num text-base font-semibold text-[#F4F6FA]">${fmt(d.rev)}</span>
          </div>
        </div>
        <div class="p-3 rounded-xl bg-white/[0.025] border border-white/[0.06] text-[10.5px] text-[#9298AA] leading-relaxed font-mono-num">
          另计现金流与挂账（不掺入酒水实收）：${d.label}会员充卡 <span class="text-[#F4F6FA]">+${fmt(d.cardTopup || 0)}</span> · 签单未回 <span class="text-[#E5687D]">${fmt(unpaidCredit)}</span> · 在桌未结 ${fmt(totalActiveUnpaid())}
        </div>
      </div>
    </div>`);
}

// 动态汇总单人/全队业绩：会员卡充值本金计入业绩，会员卡消费不计业绩（防重复算提成）
function v63CalcStaffPerf(p) {
  const bills = p.bills;
  if (!bills || !bills.length) {
    const salesAmt = p.salesAmt || Math.round((p.amt || 0) * 1.08);
    return { ...p, amt: p.amt || 0, salesAmt, topupAmt: 0, cardSpendExcluded: 0, orders: p.orders || 0 };
  }
  let amt = 0, salesAmt = 0, topupAmt = 0, cardSpendExcluded = 0, orders = 0;
  bills.forEach(b => {
    if (b.kind === 'member_spend') {
      cardSpendExcluded += (b.cardPaid || 0);
      return; // 会员卡消费不算业绩
    }
    if (b.kind === 'topup') {
      amt += (b.amt || 0);
      salesAmt += (b.amt || 0);
      topupAmt += (b.amt || 0);
      orders += 1;
      return;
    }
    amt += (b.amt || 0);
    salesAmt += (b.salesAmt || b.amt || 0);
    topupAmt += (b.topupAmt || 0);
    orders += 1;
  });
  return { ...p, amt, salesAmt, topupAmt, cardSpendExcluded, orders };
}

function v63ComputeTeam(d) {
  return (d.team || []).map(v63CalcStaffPerf).sort((a, b) => b.amt - a.amt);
}

function v63LiveTablesOf(staffName) {
  return (state.tables || []).filter(t => {
    const vs = getTableVisualState(t);
    return t.staff === staffName && (vs === 'opened' || vs === 'paid' || vs === 'postpay');
  }).map(t => {
    const vs = getTableVisualState(t);
    const spend = tableTotalSpend(t);
    const unpaid = tableUnpaidSpend(t);
    const stText = vs === 'opened' ? '已开台·待点酒' : vs === 'paid' ? '已付消费中' : '后结未付';
    return { id: t.id, area: t.area, guests: t.guests || 2, openedAt: t.openedAt || '22:00', vs, stText, spend, unpaid };
  });
}

const v63RankUi = { expandedStaff: null, activeBillIdx: {} };
function toggleV63RankStaff(name) {
  v63RankUi.expandedStaff = (v63RankUi.expandedStaff === name ? null : name);
  if (v63RankUi.expandedStaff && v63RankUi.activeBillIdx[name] == null) {
    v63RankUi.activeBillIdx[name] = 0;
  }
  openV63TeamModal(true);
}
function selectV63RankSeat(name, idx) {
  v63RankUi.activeBillIdx[name] = idx;
  openV63TeamModal(true);
}
function fmtComm(v) {
  const n = Number(v || 0);
  if (!n) return '¥0';
  return '¥' + (Number.isInteger(n) ? n : n.toFixed(1));
}

function openV63BillItemsSheet(staffName, idx) {
  const d = state.dashboardData[state.bossRange];
  const raw = (d.team || []).find(x => x.name === staffName);
  const b = raw && raw.bills && raw.bills[idx];
  if (!b) return;
  const items = b.items || [{ name: b.summary, qty: 1, price: b.salesAmt || b.cardPaid || b.amt }];
  const isTopup = b.kind === 'topup';
  const isCard = b.kind === 'member_spend';
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="openV63TeamModal(true)" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] k63-tm-sheet p-5 pt-3 pb-7" style="max-height:70%;">
        <div class="k63-tm-handle"></div>
        <div class="flex items-center justify-between gap-2 shrink-0">
          <button onclick="openV63TeamModal(true)" class="text-xs text-[#9EA6BA] hover:text-white">‹ 返回排行</button>
          <div class="text-[14px] font-semibold text-[#F4F6FA]">${isTopup ? '会员充卡凭证' : `${b.table} 桌台明细`}</div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs shrink-0">✕</button>
        </div>
        <div class="k63-tm-hero-bar">
          <div>
            <div class="text-[11px] text-[#8E95A8]">${staffName} · ${b.time} · ${b.pay}${b.qr ? ' · 客人扫码' : ''}</div>
            <div class="font-mono-num k63-tm-hero-main">${isCard ? '不计业绩' : (isTopup ? `+${fmt(b.amt)}` : fmt(b.amt))}</div>
          </div>
          ${!isTopup && !isCard ? `<div class="text-right"><div class="text-[11px] text-[#8E95A8]">折前销售</div><div class="font-mono-num k63-tm-hero-sub">${fmt(b.salesAmt)}</div></div>` : ''}
        </div>
        <div class="k63-tm-body no-scrollbar">
          <div class="k63-tm-ledger" style="padding:4px 13px;">
            ${items.map(it => `
              <div class="k63-tm-acc-line" style="padding:10px 0;cursor:default;">
                <div class="min-w-0 flex items-center gap-1.5">
                  <span class="text-[#F4F6FA] text-[12.5px] truncate">${it.name}</span>
                  <span class="font-mono-num text-[11px] text-[#7D8498] shrink-0">×${it.qty}</span>
                  ${it.tag ? `<span class="k63-tm-tag k63-tm-tag-red font-mono-num">${it.tag}</span>` : ''}
                </div>
                <span class="font-mono-num text-[13px] text-[#E5E8F0] shrink-0">${it.price ? fmt(it.price) : '¥0'}</span>
              </div>`).join('')}
          </div>
          ${b.diffNote ? `<div class="mt-2.5 text-[11px] text-[#E5687D] font-mono-num px-1">${b.diffNote}</div>` : ''}
        </div>
      </div>
    </div>`);
}

function v63TodayBookingsOf(staffName) {
  return (state.reservations || []).filter(r => r.dateLabel === '今晚' && (!staffName || r.staff === staffName));
}

function renderV63RankExpanded(p) {
  const bills = p.bills || [];
  if (!bills.length) {
    return `<div class="k63-tm-acc-box" onclick="event.stopPropagation()"><div class="text-[11px] text-[#63697B] py-2 text-center">暂无对应桌台</div></div>`;
  }
  const activeIdx = Math.min(v63RankUi.activeBillIdx[p.name] || 0, bills.length - 1);
  const b = bills[activeIdx];
  const isTopup = b.kind === 'topup';
  const isCard = b.kind === 'member_spend';
  const items = b.items || [{
    name: b.summary || `${b.table} 消费`,
    qty: 1,
    price: b.salesAmt || b.cardPaid || b.amt,
    comm: isCard ? 0 : Math.round((b.amt || 0) * 0.08 * 10) / 10
  }];
  const totalComm = isCard ? 0 : Math.round(items.reduce((s, it) => s + Number(it.comm || 0), 0) * 10) / 10;

  return `
    <div class="k63-tm-acc-box" onclick="event.stopPropagation()">
      <!-- 上排：纯桌号切换胶囊（充卡归入对应桌台明细） -->
      <div class="k63-tm-seat-row no-scrollbar">
        ${bills.map((x, idx) => {
          const on = idx === activeIdx;
          const xCard = x.kind === 'member_spend';
          const cls = `k63-tm-seat-chip font-mono-num${xCard ? ' k63-tm-seat-chip-muted' : ''}${on ? ' k63-tm-seat-chip-on' : ''}`;
          const lbl = xCard ? `${x.table}·扣卡` : x.table;
          return `<button class="${cls}" onclick="selectV63RankSeat('${p.name}', ${idx})">${lbl}</button>`;
        }).join('')}
      </div>

      <!-- 下方：当前选中桌号的商品、充卡、金额与提成详情（可清晰展示 7 条明细） -->
      <div class="k63-tm-det-meta font-mono-num">
        <span>${b.table} · ${b.time} · ${b.pay}${b.qr ? ' · 扫码' : ''}</span>
        <span style="color:${isCard ? '#7D8498' : '#F4F6FA'};">${isCard ? `扣卡 ${fmt(b.cardPaid || 0)}（不计）` : `实收 ${fmt(b.amt)}${b.salesAmt !== b.amt ? ` / 销${fmt(b.salesAmt)}` : ''}`}</span>
      </div>

      <div class="k63-tm-det-list no-scrollbar">
        ${items.map(it => `
          <div class="k63-tm-det-item">
            <div class="min-w-0 flex items-center gap-1.5">
              <span class="truncate" style="color:${it.isTopup ? '#F7B586' : '#EEF1F7'};">${it.name}</span>
              ${!it.isTopup ? `<span class="font-mono-num text-[10.5px] text-[#7D8498] shrink-0">×${it.qty}</span>` : ''}
              ${it.tag ? `<span class="k63-tm-tag ${it.isTopup ? 'k63-tm-tag-topup' : 'k63-tm-tag-red'} font-mono-num">${it.tag}</span>` : ''}
            </div>
            <div class="flex items-center gap-3 shrink-0 font-mono-num">
              <span style="color:${it.isTopup ? '#F7B586' : '#D2D8E8'};">${it.isTopup ? `+${fmt(it.price)}` : (it.price ? fmt(it.price) : '¥0')}</span>
              <span class="text-[11px] min-w-[46px] text-right" style="color:${it.comm > 0 ? '#F08A9B' : '#63697B'};">${isCard ? '不计' : (it.comm > 0 ? `提 ${fmtComm(it.comm)}` : '提 ¥0')}</span>
            </div>
          </div>`).join('')}
      </div>

      <div class="k63-tm-det-foot font-mono-num">
        <span class="text-[10.5px] text-[#8E95A8] truncate">${b.diffNote || (isCard ? '充卡时已计提成，本次不重复计' : '按实收计提成')}</span>
        <span class="shrink-0 font-medium" style="color:${totalComm > 0 ? '#F08A9B' : '#7D8498'};">提成合计 ${totalComm > 0 ? '+' : ''}${fmtComm(totalComm)}</span>
      </div>
    </div>`;
}

function openV63TeamModal(keepExpand = false) {
  if (!keepExpand) v63RankUi.expandedStaff = null;
  const d = state.dashboardData[state.bossRange];
  const teamSorted = v63ComputeTeam(d);
  const totalAmt = teamSorted.reduce((s, p) => s + p.amt, 0);
  const totalSales = teamSorted.reduce((s, p) => s + p.salesAmt, 0);
  const maxAmt = Math.max(teamSorted[0]?.amt || 0, 1);
  const champ = teamSorted[0];
  const rest = teamSorted.slice(1);
  const todayBookedTotal = v63TodayBookingsOf().length;
  const champBooks = champ ? v63TodayBookingsOf(champ.name) : [];
  const champOpen = champ && v63RankUi.expandedStaff === champ.name;

  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] k63-tm-sheet p-5 pt-3 pb-6">
        <div class="k63-tm-handle" onclick="closeOverlay()"></div>
        <div class="flex items-start justify-between gap-2 shrink-0">
          <div>
            <div class="text-[15px] font-semibold text-[#F4F6FA]">${d.label}销售业绩排行</div>
            <div class="text-[10.5px] text-[#8E95A8] mt-0.5">充卡计业绩 · 扣卡消费不计</div>
          </div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs shrink-0">✕</button>
        </div>

        <div class="k63-tm-summary">
          <div class="k63-tm-sum-cell">
            <span class="k63-tm-sum-k">实收业绩</span>
            <span class="k63-tm-sum-v font-mono-num">${fmt(totalAmt)}</span>
          </div>
          <div class="k63-tm-sum-cell k63-tm-sum-sep">
            <span class="k63-tm-sum-k">销售业绩</span>
            <span class="k63-tm-sum-v font-mono-num" style="color:#CFD6E6;">${fmt(totalSales)}</span>
          </div>
          <div class="k63-tm-sum-cell k63-tm-sum-sep">
            <span class="k63-tm-sum-k">今日总订台</span>
            <span class="k63-tm-sum-v font-mono-num" style="color:#D7C2FF;">${todayBookedTotal} 桌</span>
          </div>
        </div>

        <div class="k63-tm-body-wrap">
        <div class="k63-tm-body no-scrollbar" style="padding-bottom:14px;">
          ${champ ? `
            <div class="k63-tm-champ cursor-pointer" onclick="toggleV63RankStaff('${champ.name}')">
              <div class="flex items-center justify-between gap-2">
                <div class="flex items-center gap-2.5 min-w-0">
                  <div class="k63-av k63-av-1" style="width:34px;height:34px;font-size:13px;">${champ.short || champ.name.slice(-1)}<span class="k63-av-1-dot"></span></div>
                  <div class="min-w-0">
                    <div class="flex items-center gap-1.5">
                      <span class="k63-medal-1 font-mono-num">NO.1</span>
                      <span class="text-[15px] font-semibold text-white">${champ.name}</span>
                      ${champBooks.length ? `<span class="k63-tm-book-pill font-mono-num">订${champBooks.length}桌</span>` : ''}
                    </div>
                    <div class="font-mono-num text-[10.5px] text-[#8E95A8] mt-0.5">${champ.orders}笔${champ.topupAmt ? ` · 含充卡 ${fmt(champ.topupAmt)}` : ''}</div>
                  </div>
                </div>
                <div class="flex items-center shrink-0">
                  <div class="text-right">
                    <div class="k63-tm-champ-amt font-mono-num">${fmt(champ.amt)}</div>
                    <div class="font-mono-num text-[10px] text-[#8E95A8] mt-0.5">销售 ${fmt(champ.salesAmt)}</div>
                  </div>
                  <span class="k63-tm-chev-btn ${champOpen ? 'k63-tm-chev-btn-open' : ''}"><span class="k63-tm-chev-ico"></span></span>
                </div>
              </div>
              <div class="k63-tm-champ-bar">
                <div class="h-full rounded-full k63-ratio-s1" style="width:100%"></div>
              </div>
              ${champOpen ? renderV63RankExpanded(champ) : ''}
            </div>
          ` : '<div class="py-10 text-center text-xs text-[#63697B]">暂无业绩记录</div>'}

          ${rest.length ? `
            <div class="k63-tm-list">
              ${rest.map((p, i) => {
                const rank = i + 2;
                const barW = Math.max(8, Math.round((p.amt / maxAmt) * 100));
                const pBooks = v63TodayBookingsOf(p.name);
                const isOpen = v63RankUi.expandedStaff === p.name;
                const rankCls = rank === 2 ? 'k63-tm-rank-2' : rank === 3 ? 'k63-tm-rank-3' : '';
                const rankTxt = rank <= 3 ? rank : String(rank).padStart(2, '0');
                return `
                  <div class="k63-tm-row cursor-pointer" style="display:block;" onclick="toggleV63RankStaff('${p.name}')">
                    <div class="flex items-center justify-between gap-2">
                      <div class="flex items-center gap-2.5 min-w-0 flex-1">
                        <span class="k63-tm-rank-idx font-mono-num ${rankCls}">${rankTxt}</span>
                        <div class="min-w-0 flex-1">
                          <div class="flex items-center gap-1.5">
                            <span class="text-[13.5px] font-medium text-[#EEF1F7] truncate">${p.name}</span>
                            <span class="font-mono-num text-[10.5px] text-[#7D8498] shrink-0">${p.orders}笔</span>
                            ${pBooks.length ? `<span class="k63-tm-book-pill font-mono-num">订${pBooks.length}桌</span>` : ''}
                          </div>
                          <div class="k63-tm-bar-bg">
                            <div class="${rank <= 3 ? 'k63-tm-bar-2' : 'k63-tm-bar-n'}" style="width:${barW}%"></div>
                          </div>
                        </div>
                      </div>
                      <div class="flex items-center shrink-0 ml-2">
                        <div class="text-right">
                          <div class="font-mono-num text-[14.5px] font-medium text-[#F4F6FA]">${fmt(p.amt)}</div>
                          <div class="font-mono-num text-[10px] text-[#7D8498]">销售 ${fmt(p.salesAmt)}</div>
                        </div>
                        <span class="k63-tm-chev-btn ${isOpen ? 'k63-tm-chev-btn-open' : ''}"><span class="k63-tm-chev-ico"></span></span>
                      </div>
                    </div>
                    ${isOpen ? renderV63RankExpanded(p) : ''}
                  </div>`;
              }).join('')}
            </div>
          ` : ''}
        </div>
        <div class="k63-tm-scroll-fade"></div>
        </div>
      </div>
    </div>`);
}

const v63StaffUi = { expandedBillIdx: null };
function toggleV63StaffBill(staffName, idx) {
  v63StaffUi.expandedBillIdx = (v63StaffUi.expandedBillIdx === idx ? null : idx);
  openV63StaffDetailModal(staffName, true);
}

function openV63StaffDetailModal(staffName, keepState = false) {
  const d = state.dashboardData[state.bossRange];
  const raw = (d.team || []).find(x => x.name === staffName) || (d.team || [])[0];
  if (!raw) return openV63TeamModal();
  if (!keepState) v63StaffUi.expandedBillIdx = null;
  const p = v63CalcStaffPerf(raw);
  const diff = Math.max(0, p.salesAmt - p.amt);
  const liveTbls = v63LiveTablesOf(p.name);
  const bills = raw.bills || [
    { kind: 'order', table: 'A2', time: '22:18', pay: '微信', qr: true, amt: p.amt, salesAmt: p.salesAmt, diffNote: diff ? `赠/折 −${fmt(diff)}` : '', summary: `${d.label}汇总账单` }
  ];

  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] k63-tm-sheet p-5 pt-3 pb-6">
        <div class="k63-tm-handle"></div>
        <div class="flex items-center justify-between gap-2 shrink-0">
          <button onclick="openV63TeamModal()" class="text-xs text-[#9EA6BA] hover:text-white">‹ 返回排行</button>
          <div class="text-[14.5px] font-semibold text-[#F4F6FA]">${p.name} · ${d.label}业绩</div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs shrink-0">✕</button>
        </div>

        <!-- 极简主次数字行 -->
        <div class="k63-tm-hero-bar">
          <div>
            <div class="text-[11px] text-[#8E95A8]">实收业绩 · ${p.orders}笔</div>
            <div class="font-mono-num k63-tm-hero-main">${fmt(p.amt)}</div>
          </div>
          <div class="text-right">
            <div class="text-[11px] text-[#8E95A8]">销售业绩（折前）</div>
            <div class="font-mono-num k63-tm-hero-sub">${fmt(p.salesAmt)}</div>
          </div>
        </div>

        <!-- 此时在桌：一步直达，无需折叠 -->
        ${liveTbls.length ? `
          <div class="k63-tm-live-strip no-scrollbar">
            <span class="k63-tm-live-lbl">此时在桌</span>
            ${liveTbls.map(t => `
              <button class="k63-tm-live-chip font-mono-num" onclick="closeOverlay();switchTab('tables');openTableDetail('${t.id}')">
                <span class="k63-tm-live-dot"></span>
                <span class="font-semibold text-white">${t.id}</span>
                <span class="text-[#9CC2FF]">${fmt(t.spend)}</span>
                <span class="text-[#7AAEFF] text-[10px]">›</span>
              </button>`).join('')}
          </div>
        ` : ''}

        <!-- 极简细线账单列表：点单行就地展开酒水 -->
        <div class="k63-tm-body no-scrollbar">
          <div class="k63-tm-ledger">
            ${bills.map((b, idx) => {
              const isExp = v63StaffUi.expandedBillIdx === idx;
              const items = b.items || [{ name: b.summary, qty: 1, price: b.salesAmt || b.cardPaid || b.amt }];
              const isTopup = b.kind === 'topup';
              const isCard = b.kind === 'member_spend';
              const leftTitle = isTopup ? '会员充卡' : b.table;
              const metaSub = isTopup ? b.pay : isCard ? '会员卡扣款 · 不计' : `${b.pay}${b.qr ? ' · 扫码' : ''}`;
              const rightMain = isTopup ? `+${fmt(b.amt)}` : isCard ? '不计' : fmt(b.amt);
              const rightColor = isTopup ? '#F7B586' : isCard ? '#7D8498' : '#F4F6FA';

              return `
                <div class="k63-tm-lrow ${isCard ? 'k63-tm-lrow-muted' : ''}" onclick="toggleV63StaffBill('${p.name}', ${idx})">
                  <div class="flex items-center justify-between gap-2">
                    <div class="flex items-center gap-2 min-w-0">
                      <span class="font-mono-num text-[13.5px] font-semibold" style="color:${isTopup ? '#F7B586' : '#F4F6FA'};">${leftTitle}</span>
                      <span class="font-mono-num text-[11px] text-[#7D8498]">${b.time}</span>
                      <span class="text-[11px] text-[#8E95A8] truncate">${metaSub}</span>
                    </div>
                    <div class="flex items-center shrink-0">
                      <div class="text-right">
                        <div class="font-mono-num text-[14.5px] font-medium" style="color:${rightColor};">${rightMain}</div>
                        ${!isTopup && !isCard && b.salesAmt !== b.amt ? `<div class="font-mono-num text-[9.5px] text-[#7D8498]">销售 ${fmt(b.salesAmt)}</div>` : ''}
                      </div>
                      <span class="k63-tm-caret ${isExp ? 'k63-tm-caret-open' : ''}">▾</span>
                    </div>
                  </div>
                  ${isExp ? `
                    <div class="k63-tm-bill-expand">
                      ${items.map(it => `
                        <div class="k63-tm-item-row">
                          <span class="truncate">${it.name} <span class="font-mono-num text-[10px] text-[#7D8498]">×${it.qty}</span>${it.tag ? ` <span class="text-[10px] text-[#F08A9B]">${it.tag}</span>` : ''}</span>
                          <span class="font-mono-num text-[#CFD6E6] shrink-0">${it.price ? fmt(it.price) : '¥0'}</span>
                        </div>`).join('')}
                      ${b.diffNote ? `<div class="text-[10px] text-[#E5687D] font-mono-num pt-1 border-t border-white/[0.06]">${b.diffNote}</div>` : ''}
                    </div>` : ''}
                </div>`;
            }).join('')}
          </div>
        </div>
      </div>
    </div>`);
}

// ==================== SevenRooms x Linear Locker Wake-Up Queue ====================
function fmtPhone(p) {
  const s = String(p || '').replace(/\D/g, '');
  if (s.length === 11) return `${s.slice(0, 3)} ${s.slice(3, 7)} ${s.slice(7)}`;
  return s || '未留手机号';
}

function callGuestPhone(phone, guest) {
  const clean = String(phone || '').replace(/\D/g, '');
  if (!clean) { showToast('该客人暂未留存手机号', true); return; }
  showToast(`已唤起系统拨号：${fmtPhone(clean)}（${guest} · 小程序走 uni.makePhoneCall 直拨）`);
}

function groupExpiringLockerGuests() {
  const map = {};
  state.lockers.filter(l => l.occupied && l.expireDays <= 7).forEach(l => {
    if (!map[l.tail]) {
      map[l.tail] = {
        tail: l.tail, phone: l.phone || '', guest: l.guest, short: l.guest.slice(0, 1),
        staff: l.staff || '阿杰', lastSpend: l.lastSpend || 1000, pref: l.pref || '',
        bottles: [], minDays: l.expireDays, extended: false
      };
    }
    map[l.tail].bottles.push(l);
    map[l.tail].minDays = Math.min(map[l.tail].minDays, l.expireDays);
  });
  return Object.values(map).sort((a, b) => a.minDays - b.minDays);
}

function buildGuestWakeCopy(g, tone) {
  const names = g.bottles.map(b => `《${b.wine.split(' ')[0]}》`).join('和');
  const multi = g.bottles.length > 1 ? `那 ${g.bottles.length} 瓶${names}` : `那瓶${names}`;
  const surname = g.guest.slice(0, 1);
  const title = g.guest.includes('女') || g.guest.includes('姐') ? `${surname}姐` : `${surname}哥`;
  if (g.extended) {
    const d = g.extendedDays || 30;
    return `${title}，你存在店里的${multi}本来刚到期，我刚帮你手动免费续了 ${d} 天！这周有空过来喝呀，提前告诉我给你留个安静卡座～`;
  }
  if (g.minDays <= 0) {
    return `${title}，你存在夜航船的${multi}刚过期 ${Math.abs(g.minDays)} 天，我先帮你留着呢！要不这周过来喝，或者我帮你延期 30 天？`;
  }
  if (tone === 'polite') {
    return `${g.guest}您好，夜航船轻声提醒：您存在店里的${names}还有 ${g.minDays} 天到期。近期方便过来的话随时微信我，提前为您留位并备好${g.pref || '冰块'}。`;
  }
  return `${title}，你存的${multi}还剩 ${g.minDays} 天到期啦～这周末有空过来微醺一下吗？告诉我一声，我给你留个安静卡座！`;
}

function openLockerExpiringModal(guestTail = null) {
  state.lockerWakeGuestTail = guestTail;
  const groups = groupExpiringLockerGuests();
  if (guestTail) {
    const g = groups.find(x => x.tail === guestTail);
    if (g) { renderLockerGuestDetailSheet(g); return; }
  }

  const urgentList = groups.filter(g => !state.lockerRemindedGuests[g.tail] && g.minDays > 0 && g.minDays <= 3);
  const weekList = groups.filter(g => !state.lockerRemindedGuests[g.tail] && g.minDays > 3 && g.minDays <= 7);
  const expiredList = groups.filter(g => !state.lockerRemindedGuests[g.tail] && g.minDays <= 0);
  const doneList = groups.filter(g => !!state.lockerRemindedGuests[g.tail]);

  const tab = state.lockerWakeTab || 'urgent';
  const list = tab === 'urgent' ? urgentList : tab === 'week' ? weekList : tab === 'expired' ? expiredList : doneList;

  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-6 flex flex-col" style="height:78%;">
        <!-- Clean Header -->
        <div class="flex items-center justify-between mb-3 shrink-0">
          <div>
            <div class="text-sm font-semibold text-[#F4F6FA]">存酒到期唤醒</div>
            <div class="text-[10.5px] text-[#9298AA] mt-0.5">同客多瓶自动合并 · 3 天防打扰冷却保护</div>
          </div>
          <div class="flex items-center gap-2">
            <button onclick="state.smsAutoFallback=!state.smsAutoFallback;openLockerExpiringModal();showToast(state.smsAutoFallback?'已开启：到期前3天自动短信兜底':'已关闭自动短信兜底')" class="px-2.5 py-1 rounded-full text-[10px] border ${state.smsAutoFallback ? 'bg-[#C4253D]/15 text-[#E5687D] border-[#C4253D]/35' : 'btn-dark text-[#8E93A4]'}">自动短信 ${state.smsAutoFallback ? '开' : '关'}</button>
            <button onclick="closeOverlay()" class="w-7 h-7 rounded-full btn-dark text-xs">✕</button>
          </div>
        </div>

        <!-- Segmented Priority Queue -->
        <div class="k63-wake-seg mb-3 shrink-0">
          <button onclick="state.lockerWakeTab='urgent';openLockerExpiringModal()" class="k63-wake-tab ${tab==='urgent'?'k63-wake-tab-on':''}">3天内 (${urgentList.length})</button>
          <button onclick="state.lockerWakeTab='week';openLockerExpiringModal()" class="k63-wake-tab ${tab==='week'?'k63-wake-tab-on':''}">7天内 (${weekList.length})</button>
          <button onclick="state.lockerWakeTab='expired';openLockerExpiringModal()" class="k63-wake-tab ${tab==='expired'?'k63-wake-tab-on':''}">已过期 (${expiredList.length})</button>
          <button onclick="state.lockerWakeTab='done';openLockerExpiringModal()" class="k63-wake-tab ${tab==='done'?'k63-wake-tab-on':''}">已唤醒 (${doneList.length})</button>
        </div>

        <!-- High-Density Guest Rows (Scales cleanly from 2 to 50 guests!) -->
        <div class="flex-1 overflow-y-auto no-scrollbar space-y-2 pb-3">
          ${list.length === 0 ? `<div class="py-10 text-center text-xs text-[#63697B]">当前分组暂无待处理熟客</div>` : ''}
          ${list.map(g => {
            const bottleSummary = g.bottles.length > 1
              ? `${g.bottles.length}瓶 · ${g.bottles.map(b => b.wine.split(' ')[0]).join(' / ')}`
              : `${g.bottles[0].slot} · ${g.bottles[0].wine.split(' ')[0]} · 余${g.bottles[0].remain}成`;
            const badge = g.minDays <= 0
              ? `<span class="font-mono-num text-[10.5px] text-[#9298AA]">过期 ${Math.abs(g.minDays)}天</span>`
              : g.minDays <= 3
                ? `<span class="font-mono-num text-[10.5px] text-[#E5687D]">剩 ${g.minDays}天</span>`
                : `<span class="font-mono-num text-[10.5px] text-[#D2D8E8]">剩 ${g.minDays}天</span>`;
            const doneType = state.lockerRemindedGuests[g.tail];
            return `
              <div onclick="openLockerExpiringModal('${g.tail}')" class="k63-wake-row">
                <div class="flex items-center gap-2.5 min-w-0 flex-1">
                  <div class="k63-wake-av">${g.short}</div>
                  <div class="min-w-0 flex-1">
                    <div class="flex items-center gap-1.5">
                      <span class="text-[12.5px] font-medium text-[#F4F6FA]">${g.guest}</span>
                      <span class="text-[10.5px] text-[#9298AA] truncate">${bottleSummary}</span>
                    </div>
                    <div class="flex items-center gap-2 mt-1">
                      <button onclick="event.stopPropagation();callGuestPhone('${g.phone}','${g.guest}')" class="k63-phone-pill font-mono-num">
                        <span>☎</span><span>${fmtPhone(g.phone)}</span>
                      </button>
                    </div>
                  </div>
                </div>
                <div class="flex items-center gap-1.5 shrink-0">
                  ${badge}
                  ${g.minDays <= 0 && !doneType
                    ? `<button onclick="event.stopPropagation();openRenewLockerModal('${g.tail}')" class="px-2.5 py-1 rounded-full text-[10.5px] btn-vapor">续期</button>`
                    : `<span class="px-2.5 py-1 rounded-full text-[10.5px] ${doneType ? 'bg-white/[0.05] text-[#9298AA]' : 'btn-dark text-[#F4F6FA]'}">${doneType ? '已处理 ✓' : '唤醒 ›'}</span>`}
                </div>
              </div>`;
          }).join('')}
        </div>

        <!-- Sticky Batch Action Footer -->
        ${tab !== 'done' && list.length > 0 ? `
          <div class="k63-wake-batch shrink-0">
            <span class="text-[10.5px] text-[#9298AA] font-mono-num">本组 ${list.length} 位待处理</span>
            <div class="flex items-center gap-2">
              ${tab === 'expired' ? `<button onclick="batchRenewExpired(30)" class="px-3.5 py-2 rounded-full btn-silver text-[11px]">一键全续 30 天</button>` : ''}
              <button onclick="batchSmsLockerTab('${tab}')" class="px-4 py-2 rounded-full btn-vapor text-[11px]">批量发短信 (${list.length})</button>
            </div>
          </div>` : ''}
      </div>
    </div>`);
}

function renderLockerGuestDetailSheet(g) {
  const tone = state.lockerWakeTone || 'casual';
  const copy = buildGuestWakeCopy(g, tone);
  const doneType = state.lockerRemindedGuests[g.tail];
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 flex flex-col justify-between" style="min-height:66%;">
        <div class="space-y-4">
        <div class="flex items-center justify-between">
          <button onclick="openLockerExpiringModal(null)" class="text-xs text-[#9298AA] flex items-center gap-1">‹ 返回列表</button>
          <button onclick="closeOverlay()" class="w-7 h-7 rounded-full btn-dark text-xs">✕</button>
        </div>

          <!-- VIP At-a-Glance Header + 1-Tap Phone Dial -->
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-3">
              <div class="k63-wake-av" style="width:38px;height:38px;font-size:14px;">${g.short}</div>
              <div>
                <div class="flex items-center gap-2">
                  <span class="text-sm font-semibold text-[#F4F6FA]">${g.guest}</span>
                  <span class="font-mono-num text-[10.5px] text-[#9298AA]">上次消费 ${fmt(g.lastSpend)}</span>
                </div>
                <button onclick="callGuestPhone('${g.phone}','${g.guest}')" class="k63-phone-pill font-mono-num mt-1" style="color:#F4F6FA;">
                  <span>☎</span><span>${fmtPhone(g.phone)}</span><span class="text-[10px] text-[#E5687D]">拨打 ›</span>
                </button>
              </div>
            </div>
          </div>

        <!-- Grouped Bottles -->
        <div class="flex flex-wrap gap-1.5">
          ${g.bottles.map(b => `
            <span class="px-2.5 py-1 rounded-xl bg-white/[0.035] border border-white/[0.08] text-[10.5px] text-[#D2D8E8] font-mono-num">
              ${b.slot} ${b.wine} · 余${b.remain}成 · <span class="${b.expireDays <= 3 ? 'text-[#E5687D]' : 'text-[#9298AA]'}">${b.expireDays <= 0 ? '过期' + Math.abs(b.expireDays) + '天' : '剩' + b.expireDays + '天'}</span>
            </span>`).join('')}
        </div>

        <!-- Expired Bonus Action: Choose Renewal Period! -->
        ${g.minDays <= 0 ? `
          <div class="p-3 rounded-2xl card-crimson space-y-2.5">
            <div class="flex items-center justify-between text-xs">
              <span class="text-[#F4F6FA] font-medium">给这瓶酒续存酒周期</span>
              <span class="text-[10px] text-[#E5687D]">续完自动更新唤醒话术</span>
            </div>
            <div class="grid grid-cols-4 gap-1.5">
              ${[7, 15, 30, 60].map(days => `
                <button onclick="extendGuestLockers('${g.tail}', ${days})" class="py-2 rounded-full font-mono-num text-[11px] ${days===30 ? 'btn-silver' : 'btn-dark'}">+${days}天</button>`).join('')}
            </div>
          </div>` : ''}

        <!-- Clean Single Message Box -->
        <div class="p-3.5 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2">
          <div class="flex items-center justify-between text-[10.5px]">
            <span class="text-[#9298AA]">微信人话建议</span>
            <button onclick="state.lockerWakeTone=(state.lockerWakeTone==='casual'?'polite':'casual');openLockerExpiringModal('${g.tail}')" class="text-[#D2D8E8] underline underline-offset-2">${tone === 'casual' ? '换主理人礼貌版' : '换熟人随口约'}</button>
          </div>
          <div class="text-[12px] text-[#F4F6FA] leading-relaxed">“${copy}”</div>
        </div>

        </div>
        <!-- 3-Path Execution: WeChat Copy / Direct Phone Call / SMS -->
        <div class="space-y-2 pt-3">
          <button onclick="copyGuestWakeWechat('${g.tail}')" class="w-full py-3 rounded-full ${doneType==='wx' ? 'btn-silver' : 'btn-vapor'} text-xs">${doneType==='wx' ? '已复制话术 · 去微信粘贴发送 ✓' : '复制话术，去微信发给 TA'}</button>
          <div class="grid grid-cols-2 gap-2">
            <button onclick="callGuestPhone('${g.phone}','${g.guest}')" class="py-2.5 rounded-full btn-dark text-xs">☎ 一键拨打电话</button>
            <button onclick="sendGuestWakeSms('${g.tail}')" class="py-2.5 rounded-full btn-dark text-xs">${doneType==='sms' ? '已发提醒短信 ✓' : '发提醒短信'}</button>
          </div>
        </div>
      </div>
    </div>`);
}

function copyGuestWakeWechat(tail) {
  const g = groupExpiringLockerGuests().find(x => x.tail === tail);
  if (!g) return;
  const txt = buildGuestWakeCopy(g, state.lockerWakeTone || 'casual');
  if (navigator.clipboard && navigator.clipboard.writeText) { navigator.clipboard.writeText(txt).catch(() => {}); }
  state.lockerRemindedGuests[tail] = 'wx';
  renderApp(); openLockerExpiringModal(tail);
  showToast(`已复制 ${g.guest} 微信人话，3天内防重复提醒已开启`);
}

function sendGuestWakeSms(tail) {
  const g = groupExpiringLockerGuests().find(x => x.tail === tail);
  if (!g) return;
  state.lockerRemindedGuests[tail] = 'sms';
  renderApp(); openLockerExpiringModal(null);
  showToast(`已向 ${g.guest}（尾号 ${g.tail}）发送到期提醒短信`);
}

function assignGuestWakeStaff(tail) {
  const g = groupExpiringLockerGuests().find(x => x.tail === tail);
  if (!g) return;
  state.lockerRemindedGuests[tail] = 'assign';
  state.liveEvents.unshift({ id: uid(), kind: 'runner', table: '酒柜', title: `唤醒熟客 · ${g.guest}（归属 ${g.staff}）`, sub: `${g.bottles.length}瓶存酒临期 · 老板已转派微信跟进`, cta: '我来跟' });
  renderApp(); openLockerExpiringModal(null);
  showToast(`已派给 ${g.staff}，对方顶栏立刻收到唤醒任务`);
}

function openRenewLockerModal(tail) {
  const g = groupExpiringLockerGuests().find(x => x.tail === tail);
  if (!g) return;
  const names = g.bottles.map(b => `${b.slot} ${b.wine}`).join(' / ');
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
      <div onclick="openLockerExpiringModal(null)" class="absolute inset-0 bg-black/82 backdrop-blur-sm"></div>
      <div class="relative w-full max-w-[330px] rounded-[24px] bg-[#13131A] border border-white/[0.12] p-5 space-y-4 fade-in">
        <div class="flex items-center justify-between">
          <div>
            <div class="text-sm font-semibold text-[#F4F6FA]">存酒续期 · ${g.guest}</div>
            <div class="text-[10.5px] text-[#9298AA] mt-0.5">${names}</div>
          </div>
          <button onclick="openLockerExpiringModal(null)" class="w-7 h-7 rounded-full btn-dark text-xs">✕</button>
        </div>
        <div class="text-[11px] text-[#9298AA]">选择要延长的存放周期（从今日起重新计算到期日）：</div>
        <div class="grid grid-cols-2 gap-2">
          <button onclick="extendGuestLockers('${g.tail}', 7)" class="py-2.5 rounded-xl btn-dark text-xs font-mono-num">续 7 天</button>
          <button onclick="extendGuestLockers('${g.tail}', 15)" class="py-2.5 rounded-xl btn-dark text-xs font-mono-num">续 15 天</button>
          <button onclick="extendGuestLockers('${g.tail}', 30)" class="py-2.5 rounded-xl btn-vapor text-xs font-mono-num">续 30 天（推荐）</button>
          <button onclick="extendGuestLockers('${g.tail}', 60)" class="py-2.5 rounded-xl btn-dark text-xs font-mono-num">续 60 天</button>
        </div>
      </div>
    </div>`);
}

function extendGuestLockers(tail, days = 30) {
  const matched = state.lockers.filter(l => l.occupied && l.tail === tail && l.expireDays <= 0);
  if (!matched.length) return;
  matched.forEach(l => { l.expireDays = days; });
  const first = matched[0];
  const g = {
    tail, phone: first.phone || '', guest: first.guest, short: first.guest.slice(0, 1),
    staff: first.staff || '林夕', lastSpend: first.lastSpend || 1480, pref: first.pref || '',
    bottles: matched, minDays: days, extended: true, extendedDays: days
  };
  renderApp();
  renderLockerGuestDetailSheet(g);
  showToast(`已为 ${g.guest} 续期 ${days} 天，可顺手复制微信人话通知 TA`);
}

function batchRenewExpired(days = 30) {
  const expired = state.lockers.filter(l => l.occupied && l.expireDays <= 0);
  const guests = new Set(expired.map(l => l.tail));
  expired.forEach(l => { l.expireDays = days; });
  renderApp();
  openLockerExpiringModal(null);
  showToast(`已为 ${guests.size} 位熟客（${expired.length} 瓶过期酒）统一续期 ${days} 天`);
}

function batchSmsLockerTab(tab) {
  const groups = groupExpiringLockerGuests();
  const targets = tab === 'urgent' ? groups.filter(g => !state.lockerRemindedGuests[g.tail] && g.minDays > 0 && g.minDays <= 3)
    : tab === 'week' ? groups.filter(g => !state.lockerRemindedGuests[g.tail] && g.minDays > 3 && g.minDays <= 7)
    : groups.filter(g => !state.lockerRemindedGuests[g.tail] && g.minDays <= 0);
  targets.forEach(g => { state.lockerRemindedGuests[g.tail] = 'sms'; });
  renderApp(); openLockerExpiringModal(null);
  showToast(`已批量向 ${targets.length} 位熟客发出到期提醒短信（自动跳过近期已提醒）`);
}

function batchAssignLockerTab(tab) {
  const groups = groupExpiringLockerGuests();
  const targets = tab === 'urgent' ? groups.filter(g => !state.lockerRemindedGuests[g.tail] && g.minDays > 0 && g.minDays <= 3)
    : tab === 'week' ? groups.filter(g => !state.lockerRemindedGuests[g.tail] && g.minDays > 3 && g.minDays <= 7)
    : groups.filter(g => !state.lockerRemindedGuests[g.tail] && g.minDays <= 0);
  targets.forEach(g => { state.lockerRemindedGuests[g.tail] = 'assign'; });
  renderApp(); openLockerExpiringModal(null);
  showToast(`已将 ${targets.length} 位熟客按归属一键派给各自营销员微信跟进`);
}

function openWeChatRecapModal() {
  const d = state.dashboardData.today;
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/85 backdrop-blur-sm"></div>
      <div class="relative w-full max-w-[330px] rounded-[26px] card-crimson p-5 space-y-3.5 fade-in">
        <div class="flex items-center justify-between">
          <span class="text-[10.5px] text-[#9298AA] font-mono-num">1Kb · 微信定时推送（打烊后 / 次日 14:00）</span>
          <button onclick="closeOverlay()" class="w-7 h-7 rounded-full btn-dark text-xs">✕</button>
        </div>
        <div class="font-serif-bar text-lg text-[#F4F6FA]">今日小结 · 夜航船酒馆</div>
        <div class="text-[11px] text-[#E5687D] font-mono-num">第 42 个营业夜 · 最晚一桌 02:18 落幕</div>
        <div class="p-3 rounded-xl bg-white/[0.035] border border-white/[0.08] text-[11.5px] text-[#D2D8E8] leading-relaxed">
          今晚实收 <span class="font-mono-num text-[#F4F6FA] font-medium">${fmt(d.rev)}</span>（较上周四 +26%），22:00–23:00 贡献近一半流水；提醒：王总签单 <span class="font-mono-num text-[#E5687D]">¥1,860</span> 已超 14 天，顺手微信催一下。
        </div>
        <div class="grid grid-cols-3 gap-2 py-2.5 border-y border-white/[0.08] text-center">
          <div><div class="font-mono-num text-base font-medium">${d.orders}</div><div class="text-[10px] text-[#9298AA]">今夜结单</div></div>
          <div><div class="font-mono-num text-base font-medium">38</div><div class="text-[10px] text-[#9298AA]">出杯微醺</div></div>
          <div><div class="font-mono-num text-base font-medium">3</div><div class="text-[10px] text-[#9298AA]">留住存酒</div></div>
        </div>
        <button onclick="closeOverlay();showToast('已模拟推送今日小结与脱敏战报至老板微信')" class="w-full py-2.5 rounded-full btn-silver text-xs">保存脱敏黑金战报（隐藏金额）</button>
      </div>
    </div>`);
}

"""

html = html[:start_boss] + NEW_BOSS_SECTION + html[end_boss:]

# 9. Upgrade MoreView with 0.5.5 Account › + 订台管理 + Boss-only 经营账本 (支出明细 / 签单未回 / 14:00 微信小结) + ReservationsView
old_more_start = html.index("function renderMoreView()")
old_more_end = html.index("function openAddExpenseModal()")

NEW_MORE_AND_RES = r"""function renderMoreView() {
  const occupiedLockers = state.lockers.filter(l => l.occupied).length;
  const shiftCashExp = state.expenses.filter(e => e.isCash).reduce((s, e) => s + e.amt, 0);
  const myComm = state.commissions.reduce((s, c) => s + c.earn, 0);
  const unpaidCredit = state.creditTabs.filter(c => !c.settled).reduce((s, c) => s + c.amt, 0);
  const d = state.dashboardData.today;
  const totalExp = d.fixedDaily + state.expenses.reduce((s, e) => s + e.amt, 0);

  return `
    <div class="flex-1 overflow-y-auto no-scrollbar px-5 pb-8 space-y-4 fade-in">
      <div onclick="openAccountModal()" class="pt-1 pr-28 pb-2 border-b border-white/[0.06] cursor-pointer">
        <div class="text-base font-semibold">${state.currentStaff} · ${state.role === 'boss' ? '店主' : '当班店员'}</div>
        <div class="text-[11px] text-[#8E93A4] mt-0.5 flex items-center justify-between">
          <span class="truncate min-w-0">夜航船酒馆 · ${state.shift.name}</span>
          <span class="text-[#CFD6E6] shrink-0 whitespace-nowrap ml-2">账号 ›</span>
        </div>
      </div>

      ${state.role === 'boss' ? `
      <div class="space-y-2">
        <div class="text-[10px] text-[#6A6E80] px-1">当班（仅收银 / 店主可见）</div>
        <button onclick="openShiftCloseModal()" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
          <span>交班盲盘对账</span>
          <span class="text-[#8E93A4]">${state.shift.closed ? '待老板验收 ›' : '去交班 ›'}</span>
        </button>
        <button onclick="openAddExpenseModal()" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
          <span>记一笔零散现金支出</span>
          <span class="text-[#8E93A4] font-mono-num">本班现金 ${fmt(shiftCashExp)} ›</span>
        </button>
      </div>` : ''}

      ${state.role === 'boss' ? `
      <div class="space-y-2">
        <div class="flex items-center justify-between px-1">
          <span class="text-[10px] text-[#6A6E80]">门店管理 · 手机管店（无需开电脑）</span>
          <span class="text-[10px] text-[#8E95A8]">仅店主/店长</span>
        </div>
        <div class="k63-sm-grid">
          <button onclick="state.subScreen='shop_staff';renderApp()" class="k63-sm-tile">
            <div class="k63-sm-tile-head">
              <span class="k63-sm-badge k63-sm-badge-red">员</span>
              <span class="text-[10px] text-[#7D8498]">›</span>
            </div>
            <div class="k63-sm-title">员工与岗位</div>
            <div class="k63-sm-sub font-mono-num">${state.shopStaffs.filter(x=>x.active).length} 人在职 · 邀新</div>
          </button>
          <button onclick="state.subScreen='shop_menu';renderApp()" class="k63-sm-tile">
            <div class="k63-sm-tile-head">
              <span class="k63-sm-badge">酒</span>
              <span class="text-[10px] text-[#7D8498]">›</span>
            </div>
            <div class="k63-sm-title">酒单与沽清</div>
            <div class="k63-sm-sub font-mono-num">${state.shopMenu.filter(x=>!x.soldOut).length} 在售 · ${state.shopMenu.filter(x=>x.soldOut).length} 沽清</div>
          </button>
          <button onclick="state.subScreen='shop_tables';renderApp()" class="k63-sm-tile">
            <div class="k63-sm-tile-head">
              <span class="k63-sm-badge">台</span>
              <span class="text-[10px] text-[#7D8498]">›</span>
            </div>
            <div class="k63-sm-title">桌台与低消</div>
            <div class="k63-sm-sub font-mono-num">${state.tables.length} 桌 · ${state.tables.filter(t=>t.minSpend>0).length} 低消桌</div>
          </button>
          <button onclick="state.subScreen='shop_rules';renderApp()" class="k63-sm-tile">
            <div class="k63-sm-tile-head">
              <span class="k63-sm-badge">提</span>
              <span class="text-[10px] text-[#7D8498]">›</span>
            </div>
            <div class="k63-sm-title">提成与充卡档</div>
            <div class="k63-sm-sub font-mono-num">酒${state.shopRules.drinkRatePct}% · 充${state.shopRules.topupRatePct}% · ${state.shopRules.topupTiers.length}档</div>
          </button>
        </div>
      </div>` : ''}

      ${state.role === 'boss' ? `
      <div class="space-y-2">
        <div class="text-[10px] text-[#6A6E80] px-1">老板经营账本（仅店主可见）</div>
        <button onclick="openCreditTabsModal()" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
          <span>签单未回账本与核销</span>
          <span class="text-[#E5687D] font-mono-num">未回 ${fmt(unpaidCredit)} ›</span>
        </button>
        <button onclick="openExpenseDetailModal()" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
          <span>今日支出构成与固定日摊</span>
          <span class="text-[#CFD6E6] font-mono-num">${fmt(totalExp)} ›</span>
        </button>
        <button onclick="openAuditModal()" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
          <span>风控日志与交班验收</span>
          <span class="text-[#E5687D] font-mono-num">${state.shift.closed ? '待验收 1 班 · ' : ''}${state.auditLogs.length} 条 ›</span>
        </button>
        <button onclick="openWeChatRecapModal()" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
          <span>微信「今日小结」定时推送</span>
          <span class="text-[#8E93A4]">打烊后 / 14:00 ›</span>
        </button>
      </div>` : ''}

      <div class="space-y-2">
        <div class="text-[10px] text-[#6A6E80] px-1">客人与酒柜</div>
        ${state.role === 'boss' ? `
        <button onclick="openMemberSheet('manage', 0, '')" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
          <span>会员储值（查卡 / 充卡 / 店主退卡）</span>
          <span class="text-[#CFD6E6] font-mono-num">${(state.members || []).filter(m => !m.refunded).length} 张在用 ›</span>
        </button>` : ''}
        <button onclick="state.subScreen='lockers';renderApp()" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
          <span>数字酒柜（存取酒）</span>
          <span class="text-[#CFD6E6] font-mono-num">在存 ${occupiedLockers} 瓶 ›</span>
        </button>
        <button onclick="state.subScreen='reservations';renderApp()" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
          <span>订台管理（含明后天与过期）</span>
          <span class="text-[#CFD6E6] font-mono-num">${state.reservations.length} 个预订 ›</span>
        </button>
      </div>

      <div class="space-y-2">
        <div class="text-[10px] text-[#6A6E80] px-1">业绩</div>
        <button onclick="state.subScreen='commissions';renderApp()" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
          <span>实时单品提成明细</span>
          <span class="text-[#CFD6E6] font-mono-num">本班 ${fmt(myComm)} ›</span>
        </button>
      </div>
    </div>`;
}

function openAccountModal() {
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3">
        <div class="flex items-center justify-between">
          <span class="text-sm font-semibold">账号与门店</span>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        <div class="p-3.5 rounded-2xl card-metal text-xs space-y-1">
          <div class="text-[#F4F6FA] font-medium">${state.currentStaff} · ${state.role === 'boss' ? '店主' : '当班店员'}</div>
          <div class="text-[#9298AA]">当前门店：夜航船酒馆（6.3 体验镜像店）</div>
        </div>
        <button onclick="closeOverlay();showToast('进入修改密码页（.bp.k62 黑银皮）')" class="w-full py-3 rounded-full btn-dark text-xs">修改登录密码</button>
        <button onclick="closeOverlay();openLoginPreview()" class="w-full py-3 rounded-full bg-[#C4253D]/15 text-[#E5687D] border border-[#C4253D]/35 text-xs">退出登录（预览 6.3 登录页）</button>
      </div>
    </div>`);
}

// ==================== 6.3 极致暗场登录页 · 唯一经典招牌动效：单道冷白金刀锋光束掠过 3D 1Kb 唤醒红宝石心跳 ====================
const V63_LOGOS = {
  A: { uri: '__LOGO_URI_A__', name: '3D · 液态钛金浮雕' },
  B: { uri: '__LOGO_URI_B__', name: '3D · 切面棱柱雕塑' },
  C: { uri: '__LOGO_URI_C__', name: '3D · 摩登浮雕衬线' }
};

let v63LoginRaf = null;
let v63LoginStart = 0;
// 3D Gyroscope state: driven by real phone DeviceOrientation (wx.onAccelerometerChange in Mini Program),
// desktop pointer/touch tilt, or smooth autonomous weightless 3D figure-8 drift when resting flat.
const v63Gyro = {
  tx: 0, ty: 0,       // target normalized tilt (-1..1): tx = roll (left/right), ty = pitch (up/down)
  cx: 0, cy: 0,       // spring-smoothed current tilt
  vx: 0, vy: 0,       // velocity for subtle spring overshoot
  hasHardware: false,
  ptrActive: false,
  demoUntil: 0
};
let v63AgParticles = [];
let v63AgBoundEl = null;
let v63GyroListener = null;

function initV63AgParticles(W, H) {
  // True 3D Gyroscope Antigravity Field:
  // Shell A (116 particles): Tilted 3D equatorial vortex orbiting around 1Kb + 每一杯·都算数 (back & front Z-pass!)
  // Shell B (54 particles): Wide 3D spherical zero-gravity constellation for rich gyroscope depth parallax
  const list = [];
  const scaleR = Math.min(W * 0.44, 170);

  // Shell A: 3D tilted orbital ring wrapping 1Kb & slogan in real Z depth
  const ringCount = 116;
  for (let i = 0; i < ringCount; i++) {
    const phi = i * 2.39996323;
    const band = Math.sqrt((i + 0.5) / ringCount);
    const radius = 84 + band * (scaleR * 0.96);
    const ySpread = (((i * 37) % 100) / 100 - 0.5) * (46 + band * 54);
    const isCrimson = (i % 5 === 0) || (Math.cos(phi) > 0.42 && i % 3 === 0);
    // Slight inclination per particle so ring has lush 3D ribbon thickness
    const tiltX = -0.34 + (((i * 17) % 19) / 19 - 0.5) * 0.24;
    const tiltZ = 0.16 + (((i * 23) % 13) / 13 - 0.5) * 0.18;
    list.push({
      shell: 'ring',
      phi,
      radius,
      yOff: ySpread,
      tiltX,
      tiltZ,
      orbitSpd: (i % 7 === 0 ? -1 : 1) * (0.12 + (i % 9) * 0.016),
      len: 4.0 + (i % 4) * 1.85,
      thick: 1.05 + (i % 2) * 0.52,
      phase: i * 0.71,
      crimson: isCrimson
    });
  }

  // Shell B: Outer 3D spherical weightless field extending softly behind the frameless login horizon
  const sphereCount = 66;
  for (let j = 0; j < sphereCount; j++) {
    const u = ((j + 0.5) / sphereCount) * 2 - 1;
    const theta = j * 2.39996323;
    const radXY = Math.sqrt(Math.max(0, 1 - u * u));
    const R = scaleR * (0.94 + ((j * 29) % 17) * 0.032);
    const bx = radXY * Math.cos(theta) * R * 1.16;
    const by = u * Math.min(H * 0.36, 265) + 38;
    const bz = radXY * Math.sin(theta) * R * 0.92;
    list.push({
      shell: 'sphere',
      bx, by, bz,
      orbitSpd: 0.055 + (j % 5) * 0.012,
      len: 3.0 + (j % 3) * 1.55,
      thick: 0.9 + (j % 2) * 0.42,
      phase: j * 1.13,
      crimson: j % 5 === 0
    });
  }
  v63AgParticles = list;
}

function stopV63LoginMotion() {
  if (v63LoginRaf != null) { cancelAnimationFrame(v63LoginRaf); v63LoginRaf = null; }
  if (v63AgBoundEl) {
    v63AgBoundEl.onpointermove = null;
    v63AgBoundEl.onpointerleave = null;
    v63AgBoundEl.ontouchmove = null;
    v63AgBoundEl.ontouchend = null;
    v63AgBoundEl = null;
  }
  if (v63GyroListener) {
    window.removeEventListener('deviceorientation', v63GyroListener);
    v63GyroListener = null;
  }
  v63Gyro.ptrActive = false;
}

function project3DPoint(x, y, z, rotY, rotX, cx, cy, fov) {
  // Rotate around Y (phone left-right roll) then X (phone up-down pitch)
  const cosY = Math.cos(rotY), sinY = Math.sin(rotY);
  const x1 = x * cosY + z * sinY;
  const z1 = -x * sinY + z * cosY;

  const cosX = Math.cos(rotX), sinX = Math.sin(rotX);
  const y2 = y * cosX - z1 * sinX;
  const z2 = y * sinX + z1 * cosX;

  const safeZ = Math.min(fov - 90, z2);
  const s = fov / (fov - safeZ);
  return { sx: cx + x1 * s, sy: cy + y2 * s, z: z2, s };
}

function drawGyroOrbitRings(ctx, cx, cy, rotY, rotX, fov, rx, ry, tiltX, tiltZ, strokeColor, isFront) {
  const segs = 72;
  ctx.save();
  ctx.strokeStyle = strokeColor;
  ctx.lineWidth = isFront ? 0.72 : 0.55;
  let drawing = false;
  for (let i = 0; i <= segs; i++) {
    const a = (i / segs) * Math.PI * 2;
    let x = Math.cos(a) * rx;
    let y = 0;
    let z = Math.sin(a) * ry;
    // Apply ring's intrinsic 3D inclination
    const y1 = y * Math.cos(tiltX) - z * Math.sin(tiltX);
    const z1 = y * Math.sin(tiltX) + z * Math.cos(tiltX);
    const x2 = x * Math.cos(tiltZ) - y1 * Math.sin(tiltZ);
    const y2 = x * Math.sin(tiltZ) + y1 * Math.cos(tiltZ);

    const p = project3DPoint(x2, y2, z1, rotY, rotX, cx, cy, fov);
    const want = isFront ? (p.z >= 0) : (p.z < 0);
    if (want) {
      if (!drawing) { ctx.beginPath(); ctx.moveTo(p.sx, p.sy); drawing = true; }
      else ctx.lineTo(p.sx, p.sy);
    } else if (drawing) {
      ctx.stroke();
      drawing = false;
    }
  }
  if (drawing) ctx.stroke();
  ctx.restore();
}

function drawLogin63V2GyroAntigravity(ctxBack, ctxFront, W, H, cx, cy, rubyX, rubyY, t, now) {
  if (!v63AgParticles.length) initV63AgParticles(W, H);

  // 1. Resolve 3D Gyroscope Tilt Target:
  // Priority: (a) Active wrist-tilt showcase wave -> (b) Pointer/touch tilt -> (c) Hardware gyro -> (d) Smooth weightless figure-8 drift
  const autoX = Math.sin(t * 0.68) * 0.42 + Math.sin(t * 0.31) * 0.14;
  const autoY = Math.cos(t * 0.52) * 0.32;
  if (now < v63Gyro.demoUntil) {
    const u = 1 - (v63Gyro.demoUntil - now) / 2600;
    const env = Math.sin(u * Math.PI);
    v63Gyro.tx = Math.sin(u * Math.PI * 2.2) * 0.96 * env;
    v63Gyro.ty = Math.cos(u * Math.PI * 1.8) * 0.72 * env;
  } else if (!v63Gyro.ptrActive && !v63Gyro.hasHardware) {
    v63Gyro.tx = autoX;
    v63Gyro.ty = autoY;
  }

  // Smooth spring-damper physics (silky weighted gyroscope feel!)
  v63Gyro.vx += (v63Gyro.tx - v63Gyro.cx) * 0.11;
  v63Gyro.vy += (v63Gyro.ty - v63Gyro.cy) * 0.11;
  v63Gyro.vx *= 0.76;
  v63Gyro.vy *= 0.76;
  v63Gyro.cx += v63Gyro.vx;
  v63Gyro.cy += v63Gyro.vy;

  const gx = Math.max(-1.15, Math.min(1.15, v63Gyro.cx));
  const gy = Math.max(-1.15, Math.min(1.15, v63Gyro.cy));

  // 2. Fuse 1Kb + 每一杯·都算数 directly into the 3D Gyroscope Space!
  const stage3d = document.getElementById('v63LoginStage3d');
  const emblemEl = document.getElementById('v63LoginEmblem');
  const logoImg = document.getElementById('v63LoginLogoImg');
  const auraEl = document.getElementById('v63LoginAura');
  const sloganEl = document.getElementById('v63LoginSlogan');
  const floatY = Math.sin(t * 1.15) * 3.2;

  if (stage3d) {
    const rotYDeg = gx * 14.5;
    const rotXDeg = -gy * 10.5;
    stage3d.style.transform = `translate3d(${(gx * 5.5).toFixed(2)}px, ${(gy * 4.5 + floatY).toFixed(2)}px, 0) rotateX(${rotXDeg.toFixed(2)}deg) rotateY(${rotYDeg.toFixed(2)}deg)`;
  }
  if (auraEl) {
    auraEl.style.transform = `translate3d(${(-gx * 16).toFixed(2)}px, ${(-gy * 12).toFixed(2)}px, -28px)`;
  }
  if (logoImg) {
    const shX = (-gx * 14).toFixed(1);
    const shY = (18 - gy * 10).toFixed(1);
    const bright = (1 + Math.abs(gx) * 0.06 + Math.max(0, -gy) * 0.05).toFixed(3);
    logoImg.style.filter = `drop-shadow(${shX}px ${shY}px 28px rgba(0, 0, 0, 0.90)) brightness(${bright})`;
  }
  if (sloganEl) {
    // Slogan hovers on a slightly nearer Z-plane (+22px) so tilting creates real 3D parallax between 1Kb & slogan!
    sloganEl.style.transform = `translate3d(${(gx * 7.5).toFixed(2)}px, ${(gy * 4.2).toFixed(2)}px, 22px)`;
  }
  const horizonGlint = document.getElementById('v63LoginHorizonGlint');
  if (horizonGlint) {
    // Horizon light specular glides in sync with the 3D gyroscope so upper space & lower inputs belong to ONE light world!
    horizonGlint.style.transform = `translate3d(${(gx * 76).toFixed(1)}px, 0, 0)`;
  }

  // 3. 3D Gyroscope Camera Angles & Opening Coalesce Factor
  const rotY = gx * 0.34;
  const rotX = -gy * 0.26;
  const fov = 460;
  const openEase = Math.min(1, t / 0.95);
  const expand = 1 + Math.pow(1 - openEase, 2.6) * 0.48;
  const breath = 1 + Math.sin(t * 0.85) * 0.025;

  // 4. Back Layer: Volumetric crimson core behind 1Kb + ultra-fine back-half 3D orbital hairlines
  const rbX = rubyX - gx * 10;
  const rbY = rubyY - gy * 7;
  ctxBack.save();
  const rg = ctxBack.createRadialGradient(rbX, rbY, 3, rbX, rbY, 68);
  rg.addColorStop(0, 'rgba(229, 57, 85, 0.26)');
  rg.addColorStop(0.48, 'rgba(196, 37, 61, 0.08)');
  rg.addColorStop(1, 'rgba(196, 37, 61, 0)');
  ctxBack.fillStyle = rg;
  ctxBack.beginPath(); ctxBack.arc(rbX, rbY, 68, 0, Math.PI * 2); ctxBack.fill();
  ctxBack.restore();

  // Hairline 3D gyroscopic gimbal ellipses (back half on ctxBack, front half on ctxFront)
  const rMain = Math.min(W * 0.42, 162) * breath;
  drawGyroOrbitRings(ctxBack, cx, cy, rotY, rotX, fov, rMain, rMain * 0.78, -0.34, 0.16, 'rgba(218, 225, 240, 0.08)', false);
  drawGyroOrbitRings(ctxBack, cx, cy, rotY, rotX, fov, rMain * 0.78, rMain * 0.62, 0.28, -0.22, 'rgba(229, 57, 85, 0.08)', false);

  // 5. Project & Render All 3D Antigravity Micro-Dashes (Z-split across Back & Front canvases!)
  ctxBack.save();
  ctxFront.save();
  ctxBack.lineCap = 'round';
  ctxFront.lineCap = 'round';

  for (let i = 0; i < v63AgParticles.length; i++) {
    const p = v63AgParticles[i];
    let x, y, z, tx, ty, tz;

    if (p.shell === 'ring') {
      const ang = p.phi + t * p.orbitSpd;
      const r = p.radius * expand * breath;
      const x0 = Math.cos(ang) * r;
      const y0 = p.yOff + Math.sin(t * 0.95 + p.phase) * 4.5;
      const z0 = Math.sin(ang) * r * 0.78;
      // Tangent direction along 3D orbit for genuine curved vector-field alignment
      const dx0 = -Math.sin(ang) * 14;
      const dy0 = 0;
      const dz0 = Math.cos(ang) * 14 * 0.78;

      const cX = Math.cos(p.tiltX), sX = Math.sin(p.tiltX);
      const cZ = Math.cos(p.tiltZ), sZ = Math.sin(p.tiltZ);
      const y1 = y0 * cX - z0 * sX;
      const z1 = y0 * sX + z0 * cX;
      x = x0 * cZ - y1 * sZ;
      y = x0 * sZ + y1 * cZ;
      z = z1;

      const dy1 = dy0 * cX - dz0 * sX;
      const dz1 = dy0 * sX + dz0 * cX;
      tx = x + (dx0 * cZ - dy1 * sZ);
      ty = y + (dx0 * sZ + dy1 * cZ);
      tz = z + dz1;
    } else {
      const ang = t * p.orbitSpd;
      const cA = Math.cos(ang), sA = Math.sin(ang);
      x = (p.bx * cA + p.bz * sA) * expand;
      y = (p.by + Math.sin(t * 0.8 + p.phase) * 5.0) * expand;
      z = (-p.bx * sA + p.bz * cA) * expand;
      tx = x + (-p.bx * sA + p.bz * cA) * 0.08;
      ty = y + Math.cos(t * 0.8 + p.phase) * 2.5;
      tz = z + (-p.bx * cA - p.bz * sA) * 0.08;
    }

    const pr = project3DPoint(x, y, z, rotY, rotX, cx, cy, fov);
    const prNext = project3DPoint(tx, ty, tz, rotY, rotX, cx, cy, fov);

    const isFront = pr.z >= 14 && pr.sy < H * 0.57;
    // Depth normalization: back particles dimmer & finer, front particles sharper & richer
    const depthNorm = Math.max(0.18, Math.min(1.25, (pr.z + 170) / 310));
    // Soft twilight attenuation behind the frameless glass login zone (no abrupt hard cut!)
    const bottomMask = pr.sy > H * 0.62 ? Math.max(0.18, 1 - (pr.sy - H * 0.62) / (H * 0.34)) : 1;

    // Smart typography quiet-zone:
    // Back particles softly dim behind the logo core; front particles ONLY appear crisply around the perimeter & gently wrap edges without obstructing legibility!
    const dLogo = Math.hypot((pr.sx - cx) / 118, (pr.sy - (cy - 4)) / 54);
    const dSlogan = Math.hypot((pr.sx - cx) / 86, (pr.sy - (cy + 62)) / 20);
    const nearCore = Math.min(dLogo, dSlogan * 1.12);
    const coreMask = isFront
      ? Math.min(1, Math.max(0.0, (nearCore - 0.72) / 0.42))
      : Math.min(1, Math.max(0.14, (nearCore - 0.48) / 0.55));

    const twinkle = 0.86 + 0.14 * Math.sin(t * 1.7 + p.phase);
    const alpha = Math.min(0.92, (0.16 + 0.56 * depthNorm) * twinkle * bottomMask * coreMask);
    if (alpha < 0.025) continue;

    const ang2d = Math.atan2(prNext.sy - pr.sy, prNext.sx - pr.sx);
    const half = p.len * 0.5 * pr.s;
    const lw = Math.max(0.75, p.thick * pr.s);

    const targetCtx = isFront ? ctxFront : ctxBack;
    targetCtx.strokeStyle = p.crimson
      ? `rgba(238, 66, 96, ${alpha.toFixed(3)})`
      : `rgba(218, 226, 242, ${(alpha * (isFront ? 0.94 : 0.78)).toFixed(3)})`;
    targetCtx.lineWidth = lw;
    targetCtx.beginPath();
    targetCtx.moveTo(pr.sx - Math.cos(ang2d) * half, pr.sy - Math.sin(ang2d) * half);
    targetCtx.lineTo(pr.sx + Math.cos(ang2d) * half, pr.sy + Math.sin(ang2d) * half);
    targetCtx.stroke();
  }

  ctxBack.restore();
  ctxFront.restore();

  // 6. Front Layer: Subtle front-half 3D orbital hairlines + 2 weightless orbital micro-beads gliding smoothly along the gimbal tracks
  drawGyroOrbitRings(ctxFront, cx, cy, rotY, rotX, fov, rMain, rMain * 0.78, -0.34, 0.16, 'rgba(232, 238, 248, 0.12)', true);
  drawGyroOrbitRings(ctxFront, cx, cy, rotY, rotX, fov, rMain * 0.78, rMain * 0.62, 0.28, -0.22, 'rgba(236, 68, 96, 0.13)', true);

  // Two signature orbital micro-beads (platinum & ruby) traversing back-to-front in true 3D perspective
  const beads = [
    { a: t * 0.58, rx: rMain, ry: rMain * 0.78, tx: -0.34, tz: 0.16, col: [236, 242, 255], glow: 'rgba(229, 232, 240, 0.42)' },
    { a: -t * 0.74 + 2.2, rx: rMain * 0.78, ry: rMain * 0.62, tx: 0.28, tz: -0.22, col: [255, 86, 114], glow: 'rgba(229, 57, 85, 0.52)' }
  ];
  for (let b = 0; b < beads.length; b++) {
    const bd = beads[b];
    const x0 = Math.cos(bd.a) * bd.rx;
    const z0 = Math.sin(bd.a) * bd.ry;
    const y1 = -z0 * Math.sin(bd.tx);
    const z1 = z0 * Math.cos(bd.tx);
    const x2 = x0 * Math.cos(bd.tz) - y1 * Math.sin(bd.tz);
    const y2 = x0 * Math.sin(bd.tz) + y1 * Math.cos(bd.tz);
    const bp = project3DPoint(x2, y2, z1, rotY, rotX, cx, cy, fov);
    const isF = bp.z >= 0;
    const bCtx = isF ? ctxFront : ctxBack;
    const bAlpha = isF ? 0.92 : 0.34;
    const br = (isF ? 2.1 : 1.35) * bp.s;
    bCtx.save();
    const bg = bCtx.createRadialGradient(bp.sx, bp.sy, 0.5, bp.sx, bp.sy, br * 4.5);
    bg.addColorStop(0, bd.glow);
    bg.addColorStop(1, 'rgba(0,0,0,0)');
    bCtx.fillStyle = bg;
    bCtx.beginPath(); bCtx.arc(bp.sx, bp.sy, br * 4.5, 0, Math.PI * 2); bCtx.fill();
    bCtx.fillStyle = `rgba(${bd.col[0]}, ${bd.col[1]}, ${bd.col[2]}, ${bAlpha})`;
    bCtx.beginPath(); bCtx.arc(bp.sx, bp.sy, br, 0, Math.PI * 2); bCtx.fill();
    bCtx.restore();
  }

  // Tight, whisper-soft gyro specular sheen strictly hugging the metallic 1Kb center (never bleeds into black void)
  const glintX = cx + gx * 58;
  const glintY = cy - 10 + gy * 14;
  const glintStrength = Math.min(0.11, 0.035 + Math.hypot(gx, gy) * 0.06);
  ctxFront.save();
  ctxFront.translate(glintX, glintY);
  ctxFront.rotate(-0.26);
  ctxFront.scale(0.36, 0.72);
  const gSpec = ctxFront.createRadialGradient(0, 0, 1, 0, 0, 50);
  gSpec.addColorStop(0, `rgba(255, 255, 255, ${glintStrength.toFixed(3)})`);
  gSpec.addColorStop(0.5, `rgba(229, 232, 240, ${(glintStrength * 0.28).toFixed(3)})`);
  gSpec.addColorStop(1, 'rgba(255, 255, 255, 0)');
  ctxFront.fillStyle = gSpec;
  ctxFront.beginPath(); ctxFront.arc(0, 0, 50, 0, Math.PI * 2); ctxFront.fill();
  ctxFront.restore();
}

function drawLogin63Frame(now) {
  const canvasBack = document.getElementById('v63LoginCanvasBack');
  const canvasFront = document.getElementById('v63LoginCanvasFront');
  if (!canvasBack || !canvasFront) { stopV63LoginMotion(); return; }
  const wrap = canvasBack.parentElement;
  if (!wrap) return;
  const W = wrap.clientWidth || 393;
  const H = wrap.clientHeight || 790;
  const dpr = Math.min(window.devicePixelRatio || 2, 3);
  const rw = Math.round(W * dpr), rh = Math.round(H * dpr);
  if (canvasBack.width !== rw || canvasBack.height !== rh) {
    canvasBack.width = rw; canvasBack.height = rh;
    canvasFront.width = rw; canvasFront.height = rh;
    v63AgParticles = [];
  }
  const ctxBack = canvasBack.getContext('2d');
  const ctxFront = canvasFront.getContext('2d');
  ctxBack.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctxFront.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctxBack.clearRect(0, 0, W, H);
  ctxFront.clearRect(0, 0, W, H);

  // Locate stable center of the stage (not the tilted inner wrapper, so orbit stays rock-steady while 1Kb tilts!)
  const stage = document.getElementById('v63LoginStage');
  const wr = wrap.getBoundingClientRect();
  let ex = W * 0.5, ey = H * 0.25, ew = 238, eh = 115;
  if (stage && wr.width > 0) {
    const sr = stage.getBoundingClientRect();
    ex = sr.left - wr.left + sr.width * 0.5;
    ey = sr.top - wr.top + sr.height * 0.47;
    if (W < 380 || H < 680) { ew = 190; eh = 92; }
  }
  const rubyX = ex + ew * 0.302;
  const rubyY = ey - 10 + eh * 0.042;
  const elapsed = (now - v63LoginStart) / 1000;

  if ((state.loginUi.motion || 'v2') === 'v2') {
    drawLogin63V2GyroAntigravity(ctxBack, ctxFront, W, H, ex, ey + 6, rubyX, rubyY, elapsed, now);
    v63LoginRaf = requestAnimationFrame(drawLogin63Frame);
    return;
  }

  // Reset any 3D stage transform when switched to V1
  const stage3d = document.getElementById('v63LoginStage3d');
  const logoImg = document.getElementById('v63LoginLogoImg');
  const sloganEl = document.getElementById('v63LoginSlogan');
  if (stage3d) stage3d.style.transform = '';
  if (logoImg) logoImg.style.filter = '';
  if (sloganEl) sloganEl.style.transform = '';

  // ===== V1: Retained Classic Single Feathered Light Blade + Ruby Heartbeat =====
  const ctx = ctxFront;
  const cycleSec = 4.6;
  const t = elapsed % cycleSec;
  const phase = t / cycleSec;

  ctx.save();
  const baseGlow = ctx.createRadialGradient(rubyX, rubyY, 2, rubyX, rubyY, 44);
  baseGlow.addColorStop(0, 'rgba(229, 57, 85, 0.20)');
  baseGlow.addColorStop(0.55, 'rgba(196, 37, 61, 0.06)');
  baseGlow.addColorStop(1, 'rgba(196, 37, 61, 0)');
  ctx.fillStyle = baseGlow;
  ctx.beginPath();
  ctx.arc(rubyX, rubyY, 44, 0, Math.PI * 2);
  ctx.fill();
  ctx.restore();

  if (phase < 0.42) {
    const u = phase / 0.42;
    const ease = u < 0.5 ? 2 * u * u : 1 - Math.pow(-2 * u + 2, 2) / 2;
    const fade = Math.sin(u * Math.PI);
    const span = ew * 1.18;
    const bx = (ex - span * 0.52) + ease * span;

    ctx.save();
    ctx.translate(bx, ey - 14);
    ctx.rotate(-0.32);

    ctx.save();
    ctx.scale(0.26, 1.0);
    const rBroad = eh * 0.88;
    const gBroad = ctx.createRadialGradient(0, 0, 2, 0, 0, rBroad);
    gBroad.addColorStop(0, `rgba(255, 255, 255, ${(0.28 * fade).toFixed(3)})`);
    gBroad.addColorStop(0.35, `rgba(229, 232, 240, ${(0.12 * fade).toFixed(3)})`);
    gBroad.addColorStop(0.70, `rgba(207, 214, 230, ${(0.03 * fade).toFixed(3)})`);
    gBroad.addColorStop(1, 'rgba(255, 255, 255, 0)');
    ctx.fillStyle = gBroad;
    ctx.beginPath(); ctx.arc(0, 0, rBroad, 0, Math.PI * 2); ctx.fill();
    ctx.restore();

    ctx.save();
    ctx.scale(0.032, 1.0);
    const rCore = eh * 0.72;
    const gCore = ctx.createRadialGradient(0, 0, 1, 0, 0, rCore);
    gCore.addColorStop(0, `rgba(255, 255, 255, ${(0.56 * fade).toFixed(3)})`);
    gCore.addColorStop(0.45, `rgba(240, 244, 255, ${(0.24 * fade).toFixed(3)})`);
    gCore.addColorStop(1, 'rgba(255, 255, 255, 0)');
    ctx.fillStyle = gCore;
    ctx.beginPath(); ctx.arc(0, 0, rCore, 0, Math.PI * 2); ctx.fill();
    ctx.restore();

    ctx.restore();
  }

  const hitStart = 0.25;
  const hitDur = 0.44;
  if (phase >= hitStart && phase <= hitStart + hitDur) {
    const r = (phase - hitStart) / hitDur;
    const bloom = Math.sin(Math.min(1, r * 2.2) * Math.PI * 0.5) * Math.pow(1 - r, 1.35);

    ctx.save();
    const ign = ctx.createRadialGradient(rubyX, rubyY, 1, rubyX, rubyY, 64 + r * 26);
    ign.addColorStop(0, `rgba(255, 130, 155, ${(0.62 * bloom).toFixed(3)})`);
    ign.addColorStop(0.35, `rgba(218, 35, 65, ${(0.28 * bloom).toFixed(3)})`);
    ign.addColorStop(1, 'rgba(196, 37, 61, 0)');
    ctx.fillStyle = ign;
    ctx.beginPath(); ctx.arc(rubyX, rubyY, 64 + r * 26, 0, Math.PI * 2); ctx.fill();

    const ringR = 11 + Math.pow(r, 0.72) * 58;
    const ringA = Math.pow(1 - r, 1.85) * 0.62;
    ctx.strokeStyle = `rgba(255, 196, 210, ${ringA.toFixed(3)})`;
    ctx.lineWidth = 1.0;
    ctx.beginPath(); ctx.arc(rubyX, rubyY, ringR, 0, Math.PI * 2); ctx.stroke();

    if (r < 0.36) {
      const sp = Math.sin((r / 0.36) * Math.PI);
      const len = 13 * sp;
      ctx.strokeStyle = `rgba(255, 240, 244, ${(0.82 * sp).toFixed(3)})`;
      ctx.lineWidth = 1.0;
      ctx.beginPath();
      ctx.moveTo(rubyX - len, rubyY); ctx.lineTo(rubyX + len, rubyY);
      ctx.moveTo(rubyX, rubyY - len); ctx.lineTo(rubyX, rubyY + len);
      ctx.stroke();
    }
    ctx.restore();
  }

  v63LoginRaf = requestAnimationFrame(drawLogin63Frame);
}

function triggerGyroDemoTilt() {
  if (state.subScreen !== 'login') openLoginPreview();
  if ((state.loginUi.motion || 'v2') !== 'v2') {
    state.loginUi.motion = 'v2';
    syncLoginMotionBtns();
    renderApp();
  }
  v63Gyro.ptrActive = false;
  v63Gyro.demoUntil = performance.now() + 2600;
  showToast('正在演练手机手腕 3D 陀螺仪倾斜（小程序用原生加速度计实时驱动）');
}

function mountV63LoginMotion() {
  stopV63LoginMotion();
  v63AgParticles = [];
  v63LoginStart = performance.now();
  const wrap = document.getElementById('v63LoginWrap');
  if (wrap) {
    v63AgBoundEl = wrap;
    const updateTiltFromPtr = (cx, cy) => {
      const r = wrap.getBoundingClientRect();
      if (!r.width || !r.height) return;
      v63Gyro.tx = Math.max(-1, Math.min(1, ((cx - r.left) / r.width - 0.5) * 2));
      v63Gyro.ty = Math.max(-1, Math.min(1, ((cy - r.top) / r.height - 0.36) * 2));
      v63Gyro.ptrActive = true;
    };
    wrap.onpointermove = (e) => updateTiltFromPtr(e.clientX, e.clientY);
    wrap.onpointerleave = () => { v63Gyro.ptrActive = false; };
    wrap.ontouchmove = (e) => { if (e.touches && e.touches[0]) updateTiltFromPtr(e.touches[0].clientX, e.touches[0].clientY); };
    wrap.ontouchend = () => { v63Gyro.ptrActive = false; };
  }
  // Bind real mobile hardware gyroscope / orientation when opened on a phone
  v63GyroListener = (ev) => {
    if (typeof ev.gamma === 'number' && typeof ev.beta === 'number') {
      v63Gyro.hasHardware = true;
      v63Gyro.tx = Math.max(-1, Math.min(1, ev.gamma / 26));
      v63Gyro.ty = Math.max(-1, Math.min(1, (ev.beta - 42) / 28));
    }
  };
  window.addEventListener('deviceorientation', v63GyroListener);
  v63LoginRaf = requestAnimationFrame(drawLogin63Frame);
}

function syncLoginMotionBtns() {
  const cur = state.loginUi.motion || 'v2';
  document.querySelectorAll('.motion-btn').forEach(b => {
    const on = b.getAttribute('data-motion') === cur;
    b.className = 'motion-btn px-2 py-1 rounded-full text-[10.5px] transition-all ' + (on ? 'font-medium bg-[#C4253D] text-white' : 'text-[#8E93A4] hover:text-[#F3F4F8]');
  });
}

function selectLoginMotion(m) {
  state.loginUi.motion = m;
  syncLoginMotionBtns();
  if (state.subScreen !== 'login') openLoginPreview();
  else renderApp();
  showToast(m === 'v2' ? '已切到 V2·3D陀螺反重力（晃动手机/滑过画面体验 3D 景深！）' : '已切回 V1·经典单光束宝石共鸣');
}

function syncLoginLogoBtns() {
  const cur = state.loginUi.logo || 'A';
  document.querySelectorAll('.logo-btn').forEach(b => {
    const on = b.getAttribute('data-logo') === cur;
    b.className = 'logo-btn px-2 py-1 rounded-full text-[10.5px] transition-all ' + (on ? 'font-medium bg-[#E5E8F0] text-[#060609]' : 'text-[#8E93A4] hover:text-[#F3F4F8]');
  });
}

function selectLoginLogo(k) {
  if (!V63_LOGOS[k]) return;
  state.loginUi.logo = k;
  syncLoginLogoBtns();
  if (state.subScreen !== 'login') openLoginPreview();
  else renderApp();
  showToast('已切换 3D 标志：' + V63_LOGOS[k].name);
}

function replayLoginMotion() {
  openLoginPreview();
  showToast((state.loginUi.motion || 'v2') === 'v2' ? '已重播：3D 陀螺仪反重力星环凝聚' : '已重播：冷白金单光束扫过 3D 1Kb');
}

function openLoginPreview(mode) {
  if (mode) state.loginUi.mode = mode;
  state.loginUi.signingIn = false;
  state.subScreen = 'login';
  document.querySelectorAll('.role-btn').forEach(b => {
    const on = b.getAttribute('data-role') === 'login';
    b.className = 'role-btn px-3 py-1 rounded-full text-xs font-medium transition-all ' + (on ? 'bg-[#E5E8F0] text-[#060609]' : 'text-[#8E93A4] hover:text-[#F3F4F8]');
  });
  syncLoginLogoBtns();
  syncLoginMotionBtns();
  renderApp();
}

function renderLoginView() {
  const lg = state.loginUi;
  const isWx = lg.mode === 'wx';
  const curLogo = V63_LOGOS[lg.logo] || V63_LOGOS.A;
  return `
    <div id="v63LoginWrap" class="k63-lg-wrap">
      <canvas id="v63LoginCanvasBack" class="k63-lg-canvas k63-lg-canvas-back"></canvas>

      <div id="v63LoginStage" class="k63-lg-stage">
        <div id="v63LoginStage3d" class="k63-lg-stage-3d">
          <div id="v63LoginEmblem" class="k63-lg-emblem-wrap">
            <div id="v63LoginAura" class="k63-lg-emblem-aura"></div>
            <img id="v63LoginLogoImg" src="${curLogo.uri}" alt="1Kb" class="k63-lg-logo-img" />
          </div>
          <div id="v63LoginSlogan" class="k63-lg-slogan">
            <span class="k63-lg-slogan-wing"></span>
            <span class="k63-lg-slogan-txt">每一杯</span>
            <span class="k63-lg-slogan-dot"></span>
            <span class="k63-lg-slogan-txt">都算数</span>
            <span class="k63-lg-slogan-wing k63-lg-slogan-wing-r"></span>
          </div>
        </div>
      </div>

      <canvas id="v63LoginCanvasFront" class="k63-lg-canvas k63-lg-canvas-front"></canvas>

      <div class="k63-lg-lower">
        <div class="k63-lg-horizon"><div id="v63LoginHorizonGlint" class="k63-lg-horizon-glint"></div></div>
        <div class="k63-lg-card">
          <div class="k63-lg-mode-bar">
            <button onclick="state.loginUi.mode='pwd';renderApp()" class="k63-lg-mode-btn ${!isWx ? 'k63-lg-mode-on' : ''}">账号密码</button>
            <button onclick="state.loginUi.mode='wx';renderApp()" class="k63-lg-mode-btn ${isWx ? 'k63-lg-mode-on' : ''}">微信 · 扫码入职</button>
          </div>

          ${!isWx ? `
            <div class="k63-lg-field">
              <span class="k63-lg-flbl">账号</span>
              <span class="k63-lg-fsep"></span>
              <input type="text" value="${lg.username}" oninput="state.loginUi.username=this.value" placeholder="输入账号" class="k63-lg-input font-mono-num" />
              <span class="k63-lg-pill-mini">上次登录</span>
            </div>
            <div class="k63-lg-field">
              <span class="k63-lg-flbl">密码</span>
              <span class="k63-lg-fsep"></span>
              <input type="${lg.showPwd ? 'text' : 'password'}" value="${lg.password}" oninput="state.loginUi.password=this.value" placeholder="输入密码" class="k63-lg-input font-mono-num" />
              <span onclick="state.loginUi.showPwd=!state.loginUi.showPwd;renderApp()" class="k63-lg-eye">${lg.showPwd ? '隐藏' : '显示'}</span>
            </div>
            ${lg.needShop ? `
            <div class="k63-lg-field">
              <span class="k63-lg-flbl">门店</span>
              <span class="k63-lg-fsep"></span>
              <input type="text" value="${lg.shopName}" oninput="state.loginUi.shopName=this.value" placeholder="同账号多店时填店铺名" class="k63-lg-input" />
            </div>` : ''}
            <button onclick="submitV63Login()" class="k63-lg-cta">
              ${lg.signingIn ? '<span class="k63-lg-spinner"></span><span>正在进入门店…</span>' : '<span>进入门店 ›</span>'}
            </button>
          ` : `
            <button onclick="submitV63Login('wx')" class="k63-lg-wx-btn">
              <span>微信手机号一键登录</span>
            </button>
            <div class="k63-lg-wx-sep">
              <div class="k63-lg-wx-line"></div>
              <span class="k63-lg-wx-sep-txt">或 · 新员工 10 秒上岗</span>
              <div class="k63-lg-wx-line"></div>
            </div>
            <button onclick="openScanOnboardMock()" class="k63-lg-scan-card">
              <div class="min-w-0">
                <div class="text-[12.5px] font-medium text-[#F4F6FA]">扫店主「员工邀请码」入职</div>
                <div class="text-[10.5px] text-[#8E95A8] mt-0.5">免记英文账号与临时密码 · 扫码即绑定岗位</div>
              </div>
              <span class="px-2.5 py-1 rounded-full btn-dark text-[10.5px] text-[#CFD6E6] shrink-0">扫一扫</span>
            </button>
          `}
        </div>
      </div>
    </div>`;
}

function submitV63Login(via) {
  if (state.loginUi.signingIn) return;
  const u = (state.loginUi.username || '').trim();
  if (via !== 'wx' && !u) { showToast('请先输入账号', true); return; }
  state.loginUi.signingIn = true;
  renderApp();
  setTimeout(() => {
    state.loginUi.signingIn = false;
    quickEnterAs(u === 'daliu' ? 'staff' : 'boss');
  }, 460);
}

function quickEnterAs(role) {
  state.role = role;
  state.currentStaff = role === 'boss' ? '阿杰' : '大刘';
  state.tab = role === 'boss' ? 'dashboard' : 'tables';
  state.subScreen = null;
  updateStudioRoleBtns();
  renderApp();
  showToast(role === 'boss' ? '欢迎回来 · 店主阿杰（夜航船酒馆）' : '已进入外场模式 · 大刘（仅亮码/呼吧台）');
}

function openScanOnboardMock() {
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/82 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5">
        <div class="flex items-center justify-between">
          <div>
            <div class="text-sm font-semibold text-[#F4F6FA]">已识别门店入职邀请码</div>
            <div class="text-[10.5px] text-[#8E95A8] mt-0.5">夜航船酒馆 · 店主阿杰邀请你加入</div>
          </div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        <div class="p-3.5 rounded-2xl card-metal text-xs space-y-1.5">
          <div class="flex justify-between"><span class="text-[#8E95A8]">分配岗位</span><span class="text-[#F4F6FA] font-medium">外场服务员（扫码收款归属业绩）</span></div>
          <div class="flex justify-between"><span class="text-[#8E95A8]">现金收银权限</span><span class="text-[#8E95A8]">关闭（交吧台入箱）</span></div>
          <div class="flex justify-between"><span class="text-[#8E95A8]">酒水 / 充卡提成</span><span class="text-[#CFD6E6] font-mono-num">8% / 5%（实时可见）</span></div>
        </div>
        <button onclick="closeOverlay();quickEnterAs('staff');showToast('入职绑定成功！已自动进入外场桌台')" class="w-full py-3 rounded-full btn-vapor text-xs">确认绑定微信并立即上岗</button>
      </div>
    </div>`);
}

// ==================== 6.3 手机管店 4 件套 ====================

// 1) 员工与岗位
function renderShopStaffView() {
  const f = state.shopStaffFilter || 'all';
  const all = state.shopStaffs;
  const list = f === 'all' ? all : all.filter(s => s.group === f);
  const filters = [
    { id: 'all', l: `全部 ${all.length}` },
    { id: 'mgmt', l: '店主/店长' },
    { id: 'bar', l: '吧台/调酒' },
    { id: 'floor', l: '外场服务' }
  ];
  return `
    <div class="flex-1 flex flex-col overflow-hidden fade-in">
      <div class="k63-sub-head">
        <div class="flex items-center gap-2 min-w-0">
          <button onclick="state.subScreen=null;renderApp()" class="w-8 h-8 rounded-full btn-dark text-xs shrink-0">‹</button>
          <div class="min-w-0">
            <div class="text-sm font-semibold text-[#F4F6FA] truncate">员工与岗位</div>
            <div class="text-[10px] text-[#8E95A8]">${all.filter(x=>x.active).length} 人在职 · 停用不占名额</div>
          </div>
        </div>
      </div>

      <div class="k63-sm-action-bar">
        <div class="k63-sm-chip-row no-scrollbar">
          ${filters.map(x => `<button onclick="state.shopStaffFilter='${x.id}';renderApp()" class="k63-sm-chip ${f===x.id ? 'k63-sm-chip-on' : ''}">${x.l}</button>`).join('')}
        </div>
        <button onclick="openAddStaffModal()" class="k63-sm-add-btn">+ 招员工</button>
      </div>

      <div class="flex-1 overflow-y-auto no-scrollbar px-[18px] pb-6 space-y-2.5">
        <button onclick="openStaffInviteQrModal()" class="w-full p-3 rounded-2xl card-crimson flex items-center justify-between text-xs">
          <div class="text-left">
            <div class="text-[#F4F6FA] font-medium">生成「员工微信扫码入职码」</div>
            <div class="text-[10px] text-[#9298AA] mt-0.5">新兼职扫一扫 10 秒绑定，免记账号密码</div>
          </div>
          <span class="px-2.5 py-1 rounded-full btn-silver text-[10.5px] shrink-0">出码 ›</span>
        </button>

        ${list.map(st => `
          <div class="k63-sm-card ${st.active ? '' : 'k63-sm-card-off'} space-y-2.5">
            <div class="flex items-center justify-between gap-2">
              <div class="flex items-center gap-2.5 min-w-0">
                <div class="k63-sm-av ${st.role==='店主' ? 'k63-sm-av-boss' : ''}">${st.name.slice(-1)}</div>
                <div class="min-w-0">
                  <div class="flex items-center gap-1.5">
                    <span class="text-[13.5px] font-semibold text-[#F4F6FA] truncate">${st.name}</span>
                    <span class="k63-sm-perm">${st.role}</span>
                    ${!st.active ? '<span class="k63-sm-perm k63-sm-perm-red">已停用</span>' : ''}
                  </div>
                  <div class="text-[10px] text-[#7D8498] font-mono-num mt-0.5">账号 ${st.account} · ${st.phone}</div>
                </div>
              </div>
              ${st.role !== '店主' ? `
                <button onclick="toggleStaffActive('${st.id}')" class="k63-sm-soldout-btn ${st.active ? 'k63-sm-soldout-off' : 'k63-sm-soldout-on'}">${st.active ? '停用' : '恢复'}</button>
              ` : '<span class="text-[10px] text-[#63697B]">最高权限</span>'}
            </div>
            <div class="flex items-center justify-between gap-2 pt-2 border-t border-white/[0.06]">
              <div class="flex items-center gap-1.5 flex-wrap">
                ${st.canCash ? '<span class="k63-sm-perm k63-sm-perm-amber">可收现金/会员</span>' : '<span class="k63-sm-perm">仅扫码买单</span>'}
                ${st.canBooks ? '<span class="k63-sm-perm">看营业账本</span>' : ''}
                ${st.canRefund ? '<span class="k63-sm-perm k63-sm-perm-red">退单/撤充</span>' : ''}
              </div>
              ${st.role !== '店主' ? `<button onclick="showToast('已重置 ${st.name} 临时密码：884219（已复制，首次登录须修改）')" class="text-[10.5px] text-[#9DA4B8] shrink-0">重置密码</button>` : ''}
            </div>
          </div>`).join('')}
      </div>
    </div>`;
}

function toggleStaffActive(id) {
  const st = state.shopStaffs.find(x => x.id === id);
  if (!st) return;
  st.active = !st.active;
  renderApp();
  showToast(st.active ? `已恢复 ${st.name} 账号登录` : `已停用 ${st.name}（旧手机登录立即失效）`, !st.active);
}

function openAddStaffModal() {
  window._newStaffRole = window._newStaffRole || '外场服务员';
  const roles = [
    { name: '外场服务员', group: 'floor', canCash: false, canBooks: false, canRefund: false, desc: '仅开台点单与亮码收款，碰不到现金' },
    { name: '吧台收银', group: 'bar', canCash: true, canBooks: false, canRefund: true, desc: '可收现金/会员充扣/盲盘交班，看不到房租净利' },
    { name: '调酒师', group: 'bar', canCash: false, canBooks: false, canRefund: false, desc: '看出品与存酒，实时看自己单品提成' },
    { name: '店长', group: 'mgmt', canCash: true, canBooks: true, canRefund: true, desc: '可管员工/酒单/退单，仍看不到房租成本' }
  ];
  const cur = roles.find(r => r.name === window._newStaffRole) || roles[0];
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/82 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3">
        <div class="flex items-center justify-between">
          <div>
            <div class="text-sm font-semibold text-[#F4F6FA]">添加新员工</div>
            <div class="text-[10px] text-[#8E95A8] mt-0.5">建完自动生成临时密码 · 首次登录强制自设新密码</div>
          </div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        <div class="grid grid-cols-2 gap-2">
          <input id="sm-st-name" type="text" placeholder="员工称呼（如 小陆）" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" />
          <input id="sm-st-acc" type="text" placeholder="登录账号（如 xiaolu）" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" />
        </div>
        <div class="space-y-1.5">
          <div class="text-[10.5px] text-[#8E95A8]">选择岗位（自动配齐 11 项细粒度权限）</div>
          <div class="grid grid-cols-2 gap-2">
            ${roles.map(r => `<button onclick="window._newStaffRole='${r.name}';openAddStaffModal()" class="py-2 px-3 rounded-xl text-xs text-left ${r.name===cur.name ? 'btn-silver' : 'btn-dark'}">${r.name}</button>`).join('')}
          </div>
          <div class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] text-[10.5px] text-[#9DA4B8]">${cur.desc}</div>
        </div>
        <button onclick="saveNewStaff()" class="w-full py-3 rounded-full btn-vapor text-xs">创建账号并复制临时密码</button>
      </div>
    </div>`);
}

function saveNewStaff() {
  const name = (document.getElementById('sm-st-name')?.value || '').trim() || '小陆';
  const acc = (document.getElementById('sm-st-acc')?.value || '').trim() || ('staff' + Math.floor(10 + Math.random() * 89));
  const rn = window._newStaffRole || '外场服务员';
  const canCash = rn === '吧台收银' || rn === '店长';
  const canBooks = rn === '店长';
  const canRefund = canCash;
  const group = rn === '店长' ? 'mgmt' : rn === '外场服务员' ? 'floor' : 'bar';
  state.shopStaffs.unshift({ id: uid(), name, account: acc, role: rn, group, active: true, canCash, canBooks, canRefund, phone: '待绑定手机' });
  closeOverlay(); renderApp();
  showToast(`已开通 ${name}（账号 ${acc} / 临时密码 619420 已复制）`);
}

function openStaffInviteQrModal() {
  const QR = [1,1,1,0,1,1,1, 1,0,1,0,1,0,1, 1,1,1,1,1,1,1, 0,1,0,1,0,0,0, 1,0,1,1,0,1,1, 1,1,0,0,1,0,1, 1,1,1,0,1,1,1];
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/82 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5">
        <div class="flex items-center justify-between">
          <div>
            <div class="text-sm font-semibold text-[#F4F6FA]">员工微信扫码入职码</div>
            <div class="text-[10.5px] text-[#8E95A8] mt-0.5">24 小时内有效 · 默认岗位：外场服务员</div>
          </div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        <div class="rounded-2xl bg-white p-5 flex flex-col items-center gap-2 text-[#060609]">
          <div class="text-xs font-semibold">夜航船酒馆 · 邀请入职</div>
          <div style="width:144px;height:144px;padding:9px;border-radius:12px;background:#FFFFFF;border:1.5px solid #060609;display:grid;grid-template-columns:repeat(7,1fr);gap:3px;">
            ${QR.map(v => `<div style="background:${v ? '#060609' : '#FFFFFF'};border-radius:2px;"></div>`).join('')}
          </div>
          <div class="text-[10.5px] text-[#4A4E5A]">新员工微信扫一扫 · 自动绑定账号无需密码</div>
        </div>
        <button onclick="closeOverlay();showToast('已保存入职邀请码，可直接发进门店微信群')" class="w-full py-3 rounded-full btn-silver text-xs">发到门店微信群</button>
      </div>
    </div>`);
}

// 2) 酒单与一键沽清
function renderShopMenuView() {
  const cat = state.shopMenuCat || '全部';
  const cats = ['全部', '招牌特调', '单一麦芽', '精酿啤酒', '佐酒小食'];
  const list = cat === '全部' ? state.shopMenu : state.shopMenu.filter(m => m.cat === cat);
  return `
    <div class="flex-1 flex flex-col overflow-hidden fade-in">
      <div class="k63-sub-head">
        <div class="flex items-center gap-2 min-w-0">
          <button onclick="state.subScreen=null;renderApp()" class="w-8 h-8 rounded-full btn-dark text-xs shrink-0">‹</button>
          <div class="min-w-0">
            <div class="text-sm font-semibold text-[#F4F6FA] truncate">酒单与沽清</div>
            <div class="text-[10px] text-[#8E95A8]">在售 ${state.shopMenu.filter(x=>!x.soldOut).length} 款 · 已沽清 ${state.shopMenu.filter(x=>x.soldOut).length} 款</div>
          </div>
        </div>
      </div>

      <div class="k63-sm-action-bar">
        <div class="k63-sm-chip-row no-scrollbar">
          ${cats.map(c => `<button onclick="state.shopMenuCat='${c}';renderApp()" class="k63-sm-chip ${cat===c ? 'k63-sm-chip-on' : ''}">${c}</button>`).join('')}
        </div>
        <button onclick="openEditDrinkModal()" class="k63-sm-add-btn">+ 上新酒</button>
      </div>

      <div class="flex-1 overflow-y-auto no-scrollbar px-[18px] pb-6 space-y-2">
        ${list.map(m => `
          <div class="k63-sm-card ${m.soldOut ? 'k63-sm-card-off' : ''} flex items-center justify-between gap-2.5">
            <div onclick="openEditDrinkModal('${m.id}')" class="min-w-0 flex-1 cursor-pointer">
              <div class="flex items-center gap-1.5">
                <span class="text-[13.5px] font-medium text-[#F4F6FA] truncate">${m.name}</span>
                ${m.canStore ? '<span class="k63-sm-perm k63-sm-perm-amber">可存酒</span>' : ''}
                ${m.soldOut ? '<span class="k63-sm-perm k63-sm-perm-red">已沽清</span>' : ''}
              </div>
              <div class="text-[10.5px] text-[#7D8498] mt-0.5 flex items-center gap-2">
                <span>${m.cat}</span>
                <span>·</span>
                <span class="font-mono-num">${m.commNote}</span>
              </div>
            </div>
            <div class="flex items-center gap-2.5 shrink-0">
              <span onclick="openEditDrinkModal('${m.id}')" class="font-mono-num text-[15px] font-medium text-[#E5E8F0] cursor-pointer">${fmt(m.price)}</span>
              <button onclick="toggleDrinkSoldOut('${m.id}')" class="k63-sm-soldout-btn ${m.soldOut ? 'k63-sm-soldout-on' : 'k63-sm-soldout-off'}">${m.soldOut ? '恢复上架' : '沽清'}</button>
            </div>
          </div>`).join('')}
      </div>
    </div>`;
}

function toggleDrinkSoldOut(id) {
  const m = state.shopMenu.find(x => x.id === id);
  if (!m) return;
  m.soldOut = !m.soldOut;
  renderApp();
  showToast(m.soldOut ? `已一键沽清《${m.name}》（客人扫码端同步隐藏）` : `已恢复上架《${m.name}》`, m.soldOut);
}

function openEditDrinkModal(id) {
  const m = id ? state.shopMenu.find(x => x.id === id) : null;
  window._editDrinkCat = m ? m.cat : (window._editDrinkCat || '招牌特调');
  window._editDrinkStore = m ? !!m.canStore : false;
  const cats = ['招牌特调', '单一麦芽', '精酿啤酒', '佐酒小食'];
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/82 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3">
        <div class="flex items-center justify-between">
          <div class="text-sm font-semibold text-[#F4F6FA]">${m ? '编辑酒品 · ' + m.name : '手机上新酒'}</div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        <input id="sm-dr-name" type="text" value="${m ? m.name : ''}" placeholder="酒品名称（如 伯爵茶酸酒）" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" />
        <div class="grid grid-cols-2 gap-2">
          <input id="sm-dr-price" type="number" value="${m ? m.price : ''}" placeholder="售价（元）" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" />
          <button onclick="window._editDrinkStore=!window._editDrinkStore;this.textContent=window._editDrinkStore?'整瓶可存酒 ✓':'单杯不可存';this.className='py-2.5 rounded-xl text-xs '+(window._editDrinkStore?'btn-silver':'btn-dark')" class="py-2.5 rounded-xl text-xs ${window._editDrinkStore ? 'btn-silver' : 'btn-dark'}">${window._editDrinkStore ? '整瓶可存酒 ✓' : '单杯不可存'}</button>
        </div>
        <div class="grid grid-cols-4 gap-1.5">
          ${cats.map(c => `<button onclick="window._editDrinkCat='${c}';document.querySelectorAll('.sm-cat-btn').forEach(b=>b.className='sm-cat-btn py-2 rounded-full text-[10.5px] '+(b.dataset.c==='${c}'?'btn-silver':'btn-dark'))" data-c="${c}" class="sm-cat-btn py-2 rounded-full text-[10.5px] ${c===window._editDrinkCat ? 'btn-silver' : 'btn-dark'}">${c}</button>`).join('')}
        </div>
        <button onclick="saveDrinkItem('${m ? m.id : ''}')" class="w-full py-3 rounded-full btn-vapor text-xs">${m ? '保存修改（同步点单页）' : '立即上架酒单'}</button>
      </div>
    </div>`);
}

function saveDrinkItem(id) {
  const name = (document.getElementById('sm-dr-name')?.value || '').trim() || '伯爵茶酸酒';
  const price = Math.max(1, Number(document.getElementById('sm-dr-price')?.value) || 88);
  const cat = window._editDrinkCat || '招牌特调';
  const canStore = !!window._editDrinkStore;
  if (id) {
    const m = state.shopMenu.find(x => x.id === id);
    if (m) { m.name = name; m.price = price; m.cat = cat; m.canStore = canStore; }
  } else {
    state.shopMenu.unshift({ id: uid(), name, cat, price, soldOut: false, canStore, commNote: `全店 ${state.shopRules.drinkRatePct}%` });
  }
  closeOverlay(); renderApp();
  showToast(id ? `已更新《${name}》售价 ${fmt(price)}` : `《${name}》已上架，点单页立即可点`);
}

// 3) 桌台与包厢低消
function renderShopTablesView() {
  const areas = ['大厅', '吧台', '露台', '包厢'];
  return `
    <div class="flex-1 flex flex-col overflow-hidden fade-in">
      <div class="k63-sub-head">
        <div class="flex items-center gap-2 min-w-0">
          <button onclick="state.subScreen=null;renderApp()" class="w-8 h-8 rounded-full btn-dark text-xs shrink-0">‹</button>
          <div class="min-w-0">
            <div class="text-sm font-semibold text-[#F4F6FA] truncate">桌台与低消</div>
            <div class="text-[10px] text-[#8E95A8]">共 ${state.tables.length} 桌 · 点任意桌随时改包厢/卡座低消</div>
          </div>
        </div>
      </div>

      <div class="k63-sm-action-bar">
        <span class="text-[11px] text-[#8E95A8]">点击任意桌台可随时调整低消金额</span>
        <button onclick="openAddTableModal()" class="k63-sm-add-btn">+ 新增桌台</button>
      </div>

      <div class="flex-1 overflow-y-auto no-scrollbar px-[18px] pb-6 space-y-4">
        ${areas.map(area => {
          const ts = state.tables.filter(t => t.area === area);
          if (!ts.length) return '';
          return `
            <div class="space-y-2">
              <div class="flex items-center justify-between px-1">
                <span class="text-[11px] font-medium text-[#CFD6E6]">${area}</span>
                <span class="text-[10px] text-[#63697B] font-mono-num">${ts.length} 桌</span>
              </div>
              <div class="grid grid-cols-2 gap-2">
                ${ts.map(t => `
                  <button onclick="openEditTableMinModal('${t.id}')" class="k63-sm-card text-left flex items-center justify-between gap-2">
                    <div>
                      <div class="font-mono-num text-[15px] font-semibold text-[#F4F6FA]">${t.id}</div>
                      <div class="text-[10.5px] mt-0.5 ${t.minSpend > 0 ? 'k63-c-amber' : 'k63-c-muted'} font-mono-num">${t.minSpend > 0 ? '低消 ' + fmt(t.minSpend) : '无低消'}</div>
                    </div>
                    <span class="text-[10.5px] text-[#8E95A8]">改 ›</span>
                  </button>`).join('')}
              </div>
            </div>`;
        }).join('')}
      </div>
    </div>`;
}

function openEditTableMinModal(tid) {
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  const presets = [0, 500, 800, 1200, 2000];
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/82 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3">
        <div class="flex items-center justify-between">
          <div>
            <div class="text-sm font-semibold text-[#F4F6FA]">${t.id} · 设置桌台低消</div>
            <div class="text-[10px] text-[#8E95A8] mt-0.5">${t.area} · 搭台低消按整桌合计，差额自动补在最后结清子单</div>
          </div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        <div class="grid grid-cols-5 gap-1.5">
          ${presets.map(v => `<button onclick="document.getElementById('sm-min-val').value='${v}'" class="py-2 rounded-full font-mono-num text-[11px] ${t.minSpend===v ? 'btn-silver' : 'btn-dark'}">${v===0 ? '无' : v}</button>`).join('')}
        </div>
        <input id="sm-min-val" type="number" value="${t.minSpend}" placeholder="输入低消金额（0 为不设低消）" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" />
        <button onclick="saveTableMin('${t.id}')" class="w-full py-3 rounded-full btn-vapor text-xs">保存 ${t.id} 低消设置</button>
      </div>
    </div>`);
}

function saveTableMin(tid) {
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  t.minSpend = Math.max(0, Number(document.getElementById('sm-min-val')?.value) || 0);
  closeOverlay(); renderApp();
  showToast(`${tid} 低消已更新为 ${t.minSpend > 0 ? fmt(t.minSpend) : '无低消'}`);
}

function openAddTableModal() {
  window._newTableArea = window._newTableArea || '包厢';
  const areas = ['大厅', '吧台', '露台', '包厢'];
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/82 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3">
        <div class="flex items-center justify-between">
          <div class="text-sm font-semibold text-[#F4F6FA]">新增桌台</div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        <div class="grid grid-cols-2 gap-2">
          <input id="sm-tb-id" type="text" placeholder="桌号（如 V3 / A8）" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" />
          <input id="sm-tb-min" type="number" value="1500" placeholder="低消（元，可填 0）" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" />
        </div>
        <div class="grid grid-cols-4 gap-1.5">
          ${areas.map(a => `<button onclick="window._newTableArea='${a}';document.querySelectorAll('.sm-ar-btn').forEach(b=>b.className='sm-ar-btn py-2 rounded-full text-[11px] '+(b.dataset.a==='${a}'?'btn-silver':'btn-dark'))" data-a="${a}" class="sm-ar-btn py-2 rounded-full text-[11px] ${a===window._newTableArea ? 'btn-silver' : 'btn-dark'}">${a}</button>`).join('')}
        </div>
        <button onclick="saveNewTable()" class="w-full py-3 rounded-full btn-vapor text-xs">确认添加并生成桌码</button>
      </div>
    </div>`);
}

function saveNewTable() {
  const id = (document.getElementById('sm-tb-id')?.value || '').trim().toUpperCase() || ('V' + (state.tables.length + 1));
  const minSpend = Math.max(0, Number(document.getElementById('sm-tb-min')?.value) || 0);
  const area = window._newTableArea || '包厢';
  state.tables.push({ id, area, status: 'empty', guests: 0, staff: null, openedAt: null, minSpend, deposit: 0, linkedTo: null, vipHint: '', subBills: [] });
  closeOverlay(); renderApp();
  showToast(`已新增 ${area} ${id}（低消 ${fmt(minSpend)}）· 桌码已就绪`);
}

// 4) 提成与会员充卡档位
function renderShopRulesView() {
  const r = state.shopRules;
  return `
    <div class="flex-1 flex flex-col overflow-hidden fade-in">
      <div class="k63-sub-head">
        <div class="flex items-center gap-2 min-w-0">
          <button onclick="state.subScreen=null;renderApp()" class="w-8 h-8 rounded-full btn-dark text-xs shrink-0">‹</button>
          <div class="min-w-0">
            <div class="text-sm font-semibold text-[#F4F6FA] truncate">提成与充卡档位</div>
            <div class="text-[10px] text-[#8E95A8]">充卡算本金业绩 · 扣卡消费不重复算提成</div>
          </div>
        </div>
      </div>

      <div class="flex-1 overflow-y-auto no-scrollbar px-[18px] py-3.5 pb-6 space-y-4">
        <div class="space-y-2">
          <div class="text-[10.5px] text-[#8E95A8] px-1">全店默认提成比例</div>
          <div class="k63-sm-card space-y-3">
            <div class="flex items-center justify-between">
              <div>
                <div class="text-[13px] font-medium text-[#F4F6FA]">全店酒水实收提成</div>
                <div class="text-[10px] text-[#7D8498] mt-0.5">客人扫码单 100% 归属桌台负责员工</div>
              </div>
              <div class="k63-sm-stepper">
                <button onclick="adjustShopComm('drink', -1)" class="k63-sm-step-btn">−</button>
                <span class="font-mono-num text-[14px] font-semibold text-[#F4F6FA] min-w-[34px] text-center">${r.drinkRatePct}%</span>
                <button onclick="adjustShopComm('drink', 1)" class="k63-sm-step-btn">+</button>
              </div>
            </div>
            <div class="pt-3 border-t border-white/[0.06] flex items-center justify-between">
              <div>
                <div class="text-[13px] font-medium k63-c-peach">会员充卡本金提成</div>
                <div class="text-[10px] text-[#7D8498] mt-0.5">只按实收本金算（不含赠金 · 撤回自动冲回）</div>
              </div>
              <div class="k63-sm-stepper">
                <button onclick="adjustShopComm('topup', -1)" class="k63-sm-step-btn">−</button>
                <span class="font-mono-num text-[14px] font-semibold k63-c-peach min-w-[34px] text-center">${r.topupRatePct}%</span>
                <button onclick="adjustShopComm('topup', 1)" class="k63-sm-step-btn">+</button>
              </div>
            </div>
          </div>
        </div>

        <div class="space-y-2">
          <div class="flex items-center justify-between px-1">
            <span class="text-[10.5px] text-[#8E95A8]">高毛利整瓶固定提成（优先于全店比例）</span>
            <span class="text-[10px] text-[#CFD6E6]">${r.specials.length} 款</span>
          </div>
          <div class="k63-sm-card">
            ${r.specials.map(sp => `
              <div class="k63-sm-div-row">
                <span class="text-[#EEF1F7]">${sp.name}</span>
                <span class="font-mono-num k63-c-rose">每瓶提 +${fmt(sp.fixedYuan)}</span>
              </div>`).join('')}
          </div>
        </div>

        <div class="space-y-2">
          <div class="flex items-center justify-between px-1">
            <span class="text-[10.5px] text-[#8E95A8]">会员充值快捷档位（防暗场手抖输错赠送）</span>
            <button onclick="openEditTopupTierModal()" class="text-[10.5px] k63-c-peach">+ 新增档位</button>
          </div>
          <div class="grid grid-cols-2 gap-2">
            ${r.topupTiers.map(tr => `
              <button onclick="openEditTopupTierModal('${tr.id}')" class="k63-sm-tier-card text-left space-y-1">
                <div class="flex items-center justify-between">
                  <span class="k63-sm-tier-pill">${tr.tag}</span>
                  <span class="text-[10px] text-[#8E95A8]">改 ›</span>
                </div>
                <div class="font-mono-num text-[16px] font-semibold text-[#F4F6FA]">充 ${fmt(tr.principal)}</div>
                <div class="font-mono-num text-[11px] k63-c-peach">送 ${fmt(tr.gift)} · 到账 ${fmt(tr.principal + tr.gift)}</div>
              </button>`).join('')}
          </div>
        </div>
      </div>
    </div>`;
}

function adjustShopComm(kind, delta) {
  if (kind === 'drink') state.shopRules.drinkRatePct = Math.max(0, Math.min(30, state.shopRules.drinkRatePct + delta));
  else state.shopRules.topupRatePct = Math.max(0, Math.min(20, state.shopRules.topupRatePct + delta));
  renderApp();
  showToast(`已保存：酒水 ${state.shopRules.drinkRatePct}% · 充卡 ${state.shopRules.topupRatePct}%`);
}

function openEditTopupTierModal(id) {
  const tr = id ? state.shopRules.topupTiers.find(x => x.id === id) : null;
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/82 backdrop-blur-sm"></div>
      <div class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3">
        <div class="flex items-center justify-between">
          <div class="text-sm font-semibold text-[#F4F6FA]">${tr ? '编辑充卡档位' : '新增充卡快捷档位'}</div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        <div class="grid grid-cols-2 gap-2">
          <input id="sm-tr-pri" type="number" value="${tr ? tr.principal : 3000}" placeholder="充值本金（元）" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" />
          <input id="sm-tr-gif" type="number" value="${tr ? tr.gift : 500}" placeholder="赠送金额（元）" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" />
        </div>
        <input id="sm-tr-tag" type="text" value="${tr ? tr.tag : '主推档'}" placeholder="档位短标（如 最热卖 / 熟客档）" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" />
        <button onclick="saveTopupTier('${tr ? tr.id : ''}')" class="w-full py-3 rounded-full btn-vapor text-xs">保存档位（同步到收银充值面板）</button>
      </div>
    </div>`);
}

function saveTopupTier(id) {
  const principal = Math.max(50, Number(document.getElementById('sm-tr-pri')?.value) || 1000);
  const gift = Math.max(0, Number(document.getElementById('sm-tr-gif')?.value) || 0);
  const tag = (document.getElementById('sm-tr-tag')?.value || '').trim() || '推荐档';
  if (id) {
    const tr = state.shopRules.topupTiers.find(x => x.id === id);
    if (tr) { tr.principal = principal; tr.gift = gift; tr.tag = tag; }
  } else {
    state.shopRules.topupTiers.push({ id: uid(), principal, gift, tag });
  }
  closeOverlay(); renderApp();
  showToast(`已保存快捷档位：充 ${fmt(principal)} 送 ${fmt(gift)}`);
}

function renderReservationsView() {
  return `
    <div class="flex-1 flex flex-col overflow-hidden fade-in">
      <div class="px-5 pt-1 pb-3 pr-28 flex items-center gap-2 border-b border-white/[0.07]">
        <button onclick="state.subScreen=null;renderApp()" class="w-8 h-8 rounded-full btn-dark text-xs">‹</button>
        <div>
          <div class="text-sm font-semibold">订台管理 · ${state.reservations.length} 个预订</div>
          <div class="text-[10px] text-[#8E93A4]">桌台主图只锁今晚；明后天与过期预订在此统一处理</div>
        </div>
      </div>
      <div class="flex-1 overflow-y-auto no-scrollbar p-5 space-y-2.5">
        ${state.reservations.length === 0 ? '<div class="text-xs text-[#6A6E80] text-center py-6">暂无待处理预订</div>' : ''}
        ${state.reservations.map(r => `
          <div class="p-3.5 rounded-2xl card-metal text-xs space-y-2.5">
            <div class="flex items-center justify-between">
              <div>
                <div class="text-[#F3F4F8] font-medium">${r.table} · ${r.name} · ${r.guests}人</div>
                <div class="text-[10px] mt-0.5 ${r.overdue ? 'text-[#E5687D]' : 'text-[#8E93A4]'}">${r.dateLabel} ${r.time} 到店 · ${r.staff}</div>
              </div>
              <div class="font-mono-num text-sm text-[#CFD6E6]">${r.deposit > 0 ? '定金 ' + fmt(r.deposit) : '无定金'}</div>
            </div>
            <div class="grid grid-cols-3 gap-2">
              <button onclick="arriveResV63('${r.id}')" class="py-2 rounded-full btn-silver text-[11px]">到店开台</button>
              <button onclick="cancelResV63('${r.id}', false)" class="py-2 rounded-full btn-dark text-[11px]">退定金</button>
              <button onclick="cancelResV63('${r.id}', true)" class="py-2 rounded-full bg-[#C4253D]/15 text-[#E5687D] border border-[#C4253D]/35 text-[11px]">没收定金</button>
            </div>
          </div>`).join('')}
      </div>
    </div>`;
}

function arriveResV63(rid) {
  const idx = state.reservations.findIndex(r => r.id === rid);
  if (idx < 0) return;
  const r = state.reservations[idx];
  state.reservations.splice(idx, 1);
  const t = state.tables.find(x => x.id === r.table);
  if (t && (t.status === 'reserved' || t.status === 'empty')) {
    t.status = 'occupied'; t.guests = r.guests; t.staff = r.staff; t.openedAt = '23:18'; t.deposit = r.deposit;
    t.subBills = [{ label: '主单', partialPaid: 0, partialLogs: [], items: [] }];
  }
  state.subScreen = null; state.tab = 'tables'; renderApp();
  showToast(`${r.table} 预订客人已到店开台（定金 ${fmt(r.deposit)} 自动抵扣）`);
}

function cancelResV63(rid, forfeit) {
  const idx = state.reservations.findIndex(r => r.id === rid);
  if (idx < 0) return;
  const r = state.reservations[idx];
  state.reservations.splice(idx, 1);
  const t = state.tables.find(x => x.id === r.table);
  if (t && t.status === 'reserved' && r.dateLabel === '今晚') { t.status = 'empty'; t.deposit = 0; t.vipHint = ''; }
  if (forfeit && r.deposit > 0) {
    // 0.5.5 P0 fix: forfeit does NOT occupy table, directly books no-drink forfeited order into today's revenue
    adjustRevenue('wx', r.deposit, 1);
    state.orders.unshift({ id: uid(), table: r.table, time: '刚刚', total: r.deposit, pay: '没收预订定金', channel: 'wx', staff: '—', tag: '爽约没收', reversed: false, lines: [{ name: `爽约没收定金（${r.name}）`, qty: 1, price: r.deposit }] });
    showToast(`已没收定金 ${fmt(r.deposit)} 并入今日实收（不占桌、不计提成）`, true);
  } else {
    showToast(`已取消 ${r.table} 预订并原路退回定金 ${fmt(r.deposit)}`);
  }
  renderApp();
}

"""
html = html[:old_more_start] + NEW_MORE_AND_RES.replace("__LOGO_URI_A__", LOGO_URI_A).replace("__LOGO_URI_B__", LOGO_URI_B).replace("__LOGO_URI_C__", LOGO_URI_C) + html[old_more_end:]

# 10. Upgrade GuestLockerModal with 0.5.5 multi-bottle switch & hidden unimplemented gift button
old_guest_locker = """function openGuestLockerModal() {
  const l = state.lockers.find(x => x.slot === 'A01' && x.occupied);
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/85 backdrop-blur-sm"></div>
      <div class="relative w-full max-w-[320px] rounded-[28px] card-crimson p-5 space-y-4 fade-in">
        <div class="flex justify-between items-center"><span class="text-xs text-[#CFD6E6]">我的 1Kb 存酒黑卡</span><button onclick="closeOverlay()" class="w-7 h-7 rounded-full btn-dark text-xs">✕</button></div>
        ${l ? `
          <div class="font-serif-bar text-lg">${l.wine}</div>
          <div class="text-xs text-[#8E93A4]">${l.slot} 柜 · 剩余约 ${l.remain} 成 · ${l.expireDays} 天到期</div>
          ${state.guestPickupRequested
            ? `<div class="w-full py-3 rounded-full btn-dark text-center text-xs text-[#CFD6E6]">已通知服务员前往取酒…</div>`
            : `<button onclick="guestRequestBottlePickup('${l.slot}')" class="w-full py-3 rounded-full btn-vapor text-xs">今晚开这瓶（呼叫服务员取酒）</button>`}
          <button onclick="closeOverlay();showToast('已生成好友转赠取酒码：${l.code}')" class="w-full py-2.5 rounded-full btn-dark text-xs">转赠好友喝一杯</button>
        ` : '<div class="py-6 text-center text-xs text-[#8E93A4]">暂无在存酒水</div>'}
      </div>
    </div>`);
}

function guestRequestBottlePickup(slot) {
  const l = state.lockers.find(x => x.slot === slot);
  state.guestPickupRequested = true;
  state.liveEvents.unshift({ id: uid(), kind: 'runner', table: state.guestTableId, lockerSlot: slot, title: `${state.guestTableId} 申请取存酒 · ${slot} ${l.wine}`, sub: `${l.guest}（余 ${l.remain} 成）`, cta: '我来取' });
  closeOverlay(); showToast('已通知服务员前往酒柜取酒');
}"""

new_guest_locker = """function openGuestLockerModal() {
  const mine = state.lockers.filter(x => x.occupied && x.tail === '8842');
  const idx = Math.min(state.guestLockerIdx || 0, Math.max(mine.length - 1, 0));
  const l = mine[idx];
  const req = l && state.guestPickupSlots[l.slot];
  renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
      <div onclick="closeOverlay()" class="absolute inset-0 bg-black/85 backdrop-blur-sm"></div>
      <div class="relative w-full max-w-[320px] rounded-[28px] card-crimson p-5 space-y-4 fade-in">
        <div class="flex justify-between items-center">
          <span class="text-xs text-[#CFD6E6]">我的 1Kb 存酒黑卡${mine.length > 1 ? `（共 ${mine.length} 瓶）` : ''}</span>
          <button onclick="closeOverlay()" class="w-7 h-7 rounded-full btn-dark text-xs">✕</button>
        </div>
        ${mine.length > 1 ? `
          <div class="flex gap-1.5">
            ${mine.map((b, i) => `<button onclick="state.guestLockerIdx=${i};openGuestLockerModal()" class="flex-1 py-1.5 rounded-full text-[10.5px] font-mono-num ${i===idx ? 'btn-silver' : 'btn-dark'}">${b.slot} · ${b.wine.slice(0,4)}</button>`).join('')}
          </div>` : ''}
        ${l ? `
          <div class="font-serif-bar text-lg">${l.wine}</div>
          <div class="text-xs text-[#8E93A4]">${l.slot} 柜 · 剩余约 ${l.remain} 成 · ${l.expireDays} 天到期</div>
          ${req
            ? `<div class="w-full py-3 rounded-full btn-dark text-center text-xs text-[#CFD6E6]">已通知服务员前往 ${l.slot} 柜取酒…</div>`
            : `<button onclick="guestRequestBottlePickup('${l.slot}')" class="w-full py-3 rounded-full btn-vapor text-xs">今晚开这瓶（呼叫服务员取酒）</button>`}
        ` : '<div class="py-6 text-center text-xs text-[#8E93A4]">暂无在存酒水</div>'}
      </div>
    </div>`);
}

function guestRequestBottlePickup(slot) {
  const l = state.lockers.find(x => x.slot === slot);
  state.guestPickupSlots[slot] = true;
  state.liveEvents.unshift({ id: uid(), kind: 'runner', table: state.guestTableId, lockerSlot: slot, title: `${state.guestTableId} 申请取存酒 · ${slot} ${l.wine}`, sub: `${l.guest}（余 ${l.remain} 成）`, cta: '我来取' });
  closeOverlay(); showToast(`已通知服务员前往 ${slot} 柜取酒`);
}"""
assert old_guest_locker in html, "GuestLockerModal block not found"
html = html.replace(old_guest_locker, new_guest_locker, 1)

# Support ?tab=tables|orders|more|guest for quick screenshot verification
html = html.replace(
    "window.onload = function () {\n  updateStudioRoleBtns();\n  renderApp();\n};",
    """// ==================== 11. v0.6.11 Opening Must-Haves, Member Security & 2-Tap Guard ====================
let _v63TapKey = '';
let _v63TapTimer = null;

function v63IsArmed(key) {
  return _v63TapKey === key;
}

function v63ClearArm() {
  _v63TapKey = '';
  if (_v63TapTimer) { clearTimeout(_v63TapTimer); _v63TapTimer = null; }
}

function v63TapGuard(key, redrawFn, runFn) {
  if (_v63TapKey === key) {
    v63ClearArm();
    runFn();
    return;
  }
  _v63TapKey = key;
  if (_v63TapTimer) clearTimeout(_v63TapTimer);
  _v63TapTimer = setTimeout(() => {
    if (_v63TapKey === key) {
      _v63TapKey = '';
      if (typeof redrawFn === 'function') redrawFn();
    }
  }, 3200);
  if (typeof redrawFn === 'function') redrawFn();
}

function initV611State() {
  if (state._v611Ready) return;
  state._v611Ready = true;

  // 1) 会员卡演示库（两张同尾号 8842 演示脱敏与核验；一张已冻结卡 5910）
  state.members = [
    {
      id: 'm1', name: '林先生', phone: '13900008842', principal: 380, gift: 70, balance: 450, totalTopup: 1000, frozen: false, refunded: false,
      txns: [
        { id: 'tx1', at: '今日 21:15', principal: 500, gift: 80, method: '微信', staff: '阿杰', table: 'A1', undo: false, undone: false },
        { id: 'tx0', at: '12-08 22:10', principal: 500, gift: 50, method: '支付宝', staff: '林夕', table: 'V1', undo: false, undone: false }
      ]
    },
    {
      id: 'm2', name: '周女士', phone: '13811228842', principal: 1200, gift: 200, balance: 1400, totalTopup: 2000, frozen: false, refunded: false,
      txns: [
        { id: 'tx2', at: '12-10 22:30', principal: 2000, gift: 300, method: '微信', staff: '阿杰', table: 'V1', undo: false, undone: false }
      ]
    },
    {
      id: 'm3', name: '郑先生', phone: '13600995910', principal: 260, gift: 40, balance: 300, totalTopup: 1000, frozen: true, refunded: false,
      txns: []
    }
  ];

  // 2) 给 A1 桌预挂一瓶“开台顺手取出在饮”的存酒，直接演示离桌余量确认闭环
  const lk = state.lockers.find(x => x.occupied && !x.inUseTable);
  if (lk) {
    lk.inUseTable = 'A1';
    lk.origRemain = lk.remain || 6;
  }

  // 3) 丰富团购分类的任选套餐（点单时弹挑酒面板，不再锁死第一款）
  state.menu.forEach(m => {
    if (m.cat === '团购' || m.isGroupPkg) {
      m.isGroupPkg = true;
      m.choiceGroups = [
        { title: '招牌特调（4 选 2）', pick: 2, options: ['烟熏尼格罗尼', '紫苏金汤力', '桂花乌龙酸', '薄荷莫吉托'] },
        { title: '佐酒小食（3 选 1）', pick: 1, options: ['黑松露薯条', '盐烤混合坚果', '炭烤火腿拼盘'] }
      ];
    }
  });
  if (!state.menu.some(m => m.id === 'pkg_duo611')) {
    state.menu.push({
      id: 'pkg_duo611', cat: '团购', name: '双人微醺任选套餐', price: 168, comm: '¥10', desc: '美团/抖音通用 · 特调 4 选 2 + 小食 3 选 1',
      specs: ['标准套餐'], soldOut: false, isGroupPkg: true,
      choiceGroups: [
        { title: '招牌特调（4 选 2）', pick: 2, options: ['烟熏尼格罗尼', '紫苏金汤力', '桂花乌龙酸', '薄荷莫吉托'] },
        { title: '佐酒小食（3 选 1）', pick: 1, options: ['黑松露薯条', '盐烤混合坚果', '炭烤火腿拼盘'] }
      ]
    });
  }
}

// 手机号脱敏：店主看完整 11 位；非店主只看前 3 + **** + 后 4 位
function maskMemberPhone(phone) {
  if (!phone) return '';
  if (state.role === 'boss') return phone;
  return phone.slice(0, 3) + '****' + phone.slice(-4);
}

// ---------- A. 点单页：可滚分类 + 移走易误触沽清 + 团购任选挑酒 + 底栏草稿抽屉 ----------
renderOrderingView = function () {
  initV611State();
  const t = state.tables.find(x => x.id === state.activeTableId) || state.tables[0];
  const cats = ['特调', '整瓶', '小食', '团购'];
  const items = state.menu.filter(m => m.cat === state.orderMenuCat);
  const draftTotal = state.orderDraft.reduce((s, d) => s + d.price * d.qty, 0);
  const draftCount = state.orderDraft.reduce((s, d) => s + d.qty, 0);

  return `
    <div class="flex-1 flex flex-col overflow-hidden fade-in">
      <div class="px-5 pt-1 pb-2.5 pr-28 flex items-center gap-2 k63-bdr-b">
        <button onclick="state.subScreen=null;renderApp();openTableDetail('${t.id}')" class="w-8 h-8 rounded-full btn-dark text-xs shrink-0">‹</button>
        <div class="min-w-0">
          <div class="text-sm font-semibold truncate">${t.id} 点单</div>
          <div class="k63-fs-10 k63-txt-muted truncate">${t.subBills[state.activeSubBillIdx]?.label || '主单'} · 点酒名选规格/沽清，点 + 快加</div>
        </div>
      </div>

      <div class="flex-1 flex overflow-hidden">
        <div class="k63-cat-rail overflow-y-auto no-scrollbar py-2 flex flex-col gap-1 shrink-0">
          ${cats.map(c => `<button onclick="state.orderMenuCat='${c}';renderApp()" class="${state.orderMenuCat===c ? 'k63-cat-item-on' : 'k63-cat-item'}">${c}</button>`).join('')}
        </div>
        <div class="flex-1 overflow-y-auto no-scrollbar p-3.5 space-y-2.5 pb-6">
          ${items.map(m => {
            const hasChoice = !!(m.choiceGroups && m.choiceGroups.length);
            return `
            <div class="p-3 rounded-2xl card-metal flex items-center justify-between gap-2 ${m.soldOut ? 'opacity-45' : ''}">
              <div onclick="${m.soldOut ? `toggleSoldOut('${m.id}')` : (hasChoice ? `openGroupPkgChoiceModal('${m.id}')` : `openOrderSpecModal('${m.id}')`)}" class="min-w-0 flex-1 cursor-pointer">
                <div class="flex items-center gap-1.5">
                  <span class="font-serif-bar text-sm k63-txt-bright truncate">${m.name}</span>
                  ${m.isGroupPkg ? '<span class="k63-tag-pill shrink-0">团购任选</span>' : ''}
                </div>
                <div class="k63-fs-10 k63-txt-muted mt-0.5 font-mono-num">${fmt(m.price)}${m.comm ? ' · 提成 ' + m.comm : ''}${hasChoice ? ' · 需挑酒' : ''}</div>
              </div>
              <div class="flex items-center gap-1.5 shrink-0">
                ${m.soldOut
                  ? `<button onclick="toggleSoldOut('${m.id}')" class="k63-co-pill k63-danger-soft">已沽清 · 恢复</button>`
                  : hasChoice
                    ? `<button onclick="openGroupPkgChoiceModal('${m.id}')" class="k63-co-pill btn-silver">挑酒</button>`
                    : `<button onclick="quickAddDraft('${m.id}')" class="w-8 h-8 rounded-full btn-silver text-base leading-none">+</button>`}
              </div>
            </div>`;
          }).join('')}
        </div>
      </div>

      <div class="p-3.5 k63-bdr-t bg-[#0B0B10] flex items-center justify-between gap-2.5">
        <button onclick="openOrderDraftSheet()" class="k63-draft-pill flex items-center gap-2.5 text-left">
          <div>
            <div class="k63-fs-10 k63-txt-silver flex items-center gap-1">
              <span>已选 ${draftCount} 份</span>
              <span>${draftCount ? '▴ 改/删' : ''}</span>
            </div>
            <div class="font-mono-num text-base font-medium silver-text">${fmt(draftTotal)}</div>
          </div>
        </button>
        <button onclick="submitOrderDraft()" class="px-5 py-3 rounded-full ${draftCount ? 'btn-vapor' : 'btn-dark opacity-50'} text-xs shrink-0">落单并出吧台票</button>
      </div>
    </div>`;
};

quickAddDraft = function (menuId, spec, hold) {
  initV611State();
  const m = state.menu.find(x => x.id === menuId);
  if (!m) return;
  if (!spec && m.choiceGroups && m.choiceGroups.length) {
    openGroupPkgChoiceModal(menuId);
    return;
  }
  const chosenSpec = spec || (m.specs && m.specs[0]) || '标准';
  const extra = chosenSpec.includes('+¥20') ? 20 : chosenSpec.includes('+¥25') ? 25 : 0;
  const price = m.price + extra;
  const exist = state.orderDraft.find(d => d.menuId === m.id && d.spec === chosenSpec && (d.state === (hold ? 'held' : 'served')));
  if (exist) {
    exist.qty += 1;
  } else {
    state.orderDraft.push({
      uid: uid(), menuId: m.id, name: m.name, spec: chosenSpec, qty: 1, price,
      state: hold ? 'held' : 'served', gifted: false, paidOnline: false, isBottle: !!m.isBottle, isGroupPkg: !!m.isGroupPkg, rushed: false
    });
  }
  showToast(`已加：${m.name}`);
  renderApp();
};

openOrderSpecModal = function (menuId) {
  const m = state.menu.find(x => x.id === menuId);
  if (!m) return;
  window._specChosen = (m.specs && m.specs[0]) || '标准';
  window._specHold = false;
  const draw = () => renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="closeOverlay()" class="absolute inset-0 k63-modal-backdrop"></div>
      <div class="relative sheet-up k63-sheet-box p-5 pb-7 space-y-4">
        <div class="flex items-center justify-between">
          <div>
            <div class="font-serif-bar text-base k63-txt-bright">${m.name}</div>
            <div class="k63-fs-11 k63-txt-muted mt-0.5">${m.desc || fmt(m.price)}</div>
          </div>
          <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        <div class="flex gap-2 flex-wrap">
          ${(m.specs || ['标准']).map(s => `<button onclick="window._specChosen='${s}';window._redrawSpec()" class="px-3.5 py-2 rounded-full text-xs ${window._specChosen===s ? 'btn-silver' : 'btn-dark'}">${s}</button>`).join('')}
        </div>
        <div class="flex items-center justify-between py-2 k63-bdr-t">
          <span class="text-xs k63-txt-muted">下单先稍后上（等客人喊再出）</span>
          <button onclick="window._specHold=!window._specHold;window._redrawSpec()" class="px-3 py-1 rounded-full k63-fs-11 ${window._specHold ? 'btn-vapor' : 'btn-dark'}">${window._specHold ? '稍后上' : '立即出'}</button>
        </div>
        <div class="grid grid-cols-3 gap-2">
          <button onclick="toggleSoldOut('${m.id}'); closeOverlay()" class="py-3 rounded-full k63-danger-soft text-xs">${m.soldOut ? '恢复在售' : '设为沽清'}</button>
          <button onclick="quickAddDraft('${m.id}', window._specChosen, window._specHold); closeOverlay()" class="col-span-2 py-3 rounded-full btn-vapor text-xs">加入本轮</button>
        </div>
      </div>
    </div>`);
  window._redrawSpec = draw;
  draw();
};

function openGroupPkgChoiceModal(menuId) {
  initV611State();
  const m = state.menu.find(x => x.id === menuId);
  if (!m || !m.choiceGroups) return;
  window._pkgPicks = m.choiceGroups.map(g => g.options.slice(0, g.pick));
  const draw = () => {
    const allReady = m.choiceGroups.every((g, gi) => window._pkgPicks[gi].length === g.pick);
    const summary = window._pkgPicks.flat().join(' + ');
    renderOverlay(`
      <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
        <div onclick="closeOverlay()" class="absolute inset-0 k63-modal-backdrop"></div>
        <div class="relative sheet-up k63-sheet-box p-5 pb-7 space-y-3.5">
          <div class="flex items-center justify-between">
            <div>
              <div class="text-sm font-semibold k63-txt-bright">${m.name} · 套餐挑酒</div>
              <div class="k63-fs-10 k63-txt-muted mt-0.5">按客人点选出票，绝不锁死默认首款 · ${fmt(m.price)}</div>
            </div>
            <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
          </div>
          ${m.choiceGroups.map((g, gi) => {
            const cur = window._pkgPicks[gi];
            return `
              <div class="k63-pkg-grp space-y-2">
                <div class="flex items-center justify-between text-xs">
                  <span class="font-medium k63-txt-bright">${g.title}</span>
                  <span class="font-mono-num k63-fs-11 ${cur.length === g.pick ? 'k63-txt-silver' : 'k63-txt-danger'}">已选 ${cur.length}/${g.pick}</span>
                </div>
                <div class="grid grid-cols-2 gap-1.5">
                  ${g.options.map(opt => {
                    const on = cur.includes(opt);
                    return `<button onclick="window._pkgToggle(${gi}, '${opt}')" class="py-2 px-2.5 rounded-xl text-xs text-left truncate ${on ? 'btn-silver' : 'btn-dark'}">${on ? '✓ ' : ''}${opt}</button>`;
                  }).join('')}
                </div>
              </div>`;
          }).join('')}
          <div class="k63-fs-11 k63-txt-muted truncate">已搭：${summary || '请按组挑满'}</div>
          <button onclick="${allReady ? `quickAddDraft('${m.id}', '${summary.replace(/'/g, '')}', false); closeOverlay()` : ''}" class="w-full py-3 rounded-full text-xs ${allReady ? 'btn-vapor' : 'btn-dark opacity-50'}">${allReady ? '选好加入本轮 · ' + fmt(m.price) : '请先挑满各组酒品'}</button>
        </div>
      </div>`);
  };
  window._pkgToggle = function (gi, opt) {
    const g = m.choiceGroups[gi];
    const arr = window._pkgPicks[gi];
    const idx = arr.indexOf(opt);
    if (idx >= 0) arr.splice(idx, 1);
    else if (g.pick === 1) window._pkgPicks[gi] = [opt];
    else if (arr.length < g.pick) arr.push(opt);
    else { arr.shift(); arr.push(opt); }
    draw();
  };
  draw();
}

function openOrderDraftSheet() {
  if (!state.orderDraft.length) {
    showToast('本轮还没有点选酒品');
    return;
  }
  const draw = () => {
    if (!state.orderDraft.length) { closeOverlay(); renderApp(); return; }
    const total = state.orderDraft.reduce((s, d) => s + d.price * d.qty, 0);
    const cnt = state.orderDraft.reduce((s, d) => s + d.qty, 0);
    const clearArmed = v63IsArmed('draft_clear');
    renderOverlay(`
      <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
        <div onclick="v63ClearArm();closeOverlay()" class="absolute inset-0 k63-modal-backdrop"></div>
        <div class="relative sheet-up k63-sheet-box p-5 pb-7 space-y-3.5">
          <div class="flex items-center justify-between">
            <div>
              <div class="text-sm font-semibold k63-txt-bright">本轮待落单草稿 · ${cnt} 份</div>
              <div class="k63-fs-10 k63-txt-muted mt-0.5">落单前可随时增减份数、切换稍后上</div>
            </div>
            <div class="flex items-center gap-1.5">
              <button onclick="v63TapGuard('draft_clear', window._redrawDraft, function(){ state.orderDraft=[]; closeOverlay(); renderApp(); showToast('已清空本轮草稿'); })" class="k63-co-pill ${clearArmed ? 'k63-tap-armed' : 'k63-danger-soft'}">${clearArmed ? '再点确认清空' : '清空'}</button>
              <button onclick="v63ClearArm();closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
            </div>
          </div>
          <div class="space-y-2">
            ${state.orderDraft.map((d, idx) => `
              <div class="p-3 rounded-2xl card-metal flex items-center justify-between gap-2 text-xs">
                <div class="min-w-0 flex-1">
                  <div class="font-medium k63-txt-bright truncate">${d.name}</div>
                  <div class="k63-fs-10 k63-txt-muted truncate mt-0.5">${d.spec} · ${fmt(d.price)}</div>
                </div>
                <div class="flex items-center gap-1.5 shrink-0">
                  <button onclick="state.orderDraft[${idx}].state = state.orderDraft[${idx}].state==='held' ? 'served' : 'held'; renderApp(); window._redrawDraft()" class="k63-co-pill ${d.state==='held' ? 'btn-silver' : 'btn-dark'}">${d.state==='held' ? '稍后上' : '即出'}</button>
                  <button onclick="window._stepDraft(${idx}, -1)" class="w-7 h-7 rounded-full btn-dark font-mono-num">−</button>
                  <span class="font-mono-num text-xs w-4 text-center">${d.qty}</span>
                  <button onclick="window._stepDraft(${idx}, 1)" class="w-7 h-7 rounded-full btn-silver font-mono-num">+</button>
                </div>
              </div>`).join('')}
          </div>
          <button onclick="closeOverlay(); submitOrderDraft()" class="w-full py-3.5 rounded-full btn-vapor text-xs">确认落单 ${cnt} 份 · ${fmt(total)}</button>
        </div>
      </div>`);
  };
  window._redrawDraft = draw;
  window._stepDraft = function (idx, delta) {
    const it = state.orderDraft[idx];
    if (!it) return;
    it.qty += delta;
    if (it.qty <= 0) state.orderDraft.splice(idx, 1);
    renderApp();
    draw();
  };
  draw();
}

// ---------- B. 收银结账台：老板免单/深折/立减 + 团购代金券 + 在饮存酒离桌余量确认 + 重算防抖锁 ----------
startCheckout = function () {
  initV611State();
  closeOverlay();
  const tid = state.activeTableId || 'A1';
  const bottle = state.lockers.find(x => x.occupied && x.inUseTable === tid);
  state.checkout = {
    discountRate: 1,
    reduceAmt: 0,
    freeComp: false,
    showDealTray: false,
    roundZero: false,
    splitMode: false,
    splitSelected: [],
    includeLinked: true,
    waiveMinSpend: false,
    voucherFace: 0,
    voucherPaid: 0,
    voucherPlatform: '美团',
    voucherCount: 0,
    wineRemainChoice: bottle ? 0 : null,
    recalcBusy: false
  };
  state.subScreen = 'checkout';
  renderApp();
};

function triggerCheckoutRecalc(mutFn) {
  if (!state.checkout) return;
  mutFn();
  state.checkout.recalcBusy = true;
  renderApp();
  setTimeout(() => {
    if (state.checkout) {
      state.checkout.recalcBusy = false;
      if (state.subScreen === 'checkout') renderApp();
    }
  }, 180);
}

calcCheckoutMetrics = function () {
  initV611State();
  const t = state.tables.find(x => x.id === state.activeTableId) || state.tables[0];
  const sb = t.subBills[state.activeSubBillIdx] || t.subBills[0] || { label: '主单', items: [], partialPaid: 0 };
  const isSingleSubBill = t.subBills.length <= 1;
  const linkedT = isSingleSubBill && t.linkedTo && state.checkout.includeLinked ? state.tables.find(x => x.id === t.linkedTo) : null;
  const activeItems = [...sb.items, ...(linkedT ? linkedT.subBills.flatMap(x => x.items) : [])].filter(i => !i.gifted && !i.paidOnline);

  let targetItems = activeItems;
  if (state.checkout.splitMode) targetItems = activeItems.filter(i => state.checkout.splitSelected.includes(i.uid));

  const groupItems = targetItems.filter(i => i.isGroupPkg);
  const normalItems = targetItems.filter(i => !i.isGroupPkg);

  const groupDue = groupItems.reduce((s, i) => s + i.price * i.qty, 0);
  const normalRaw = normalItems.reduce((s, i) => s + i.price * i.qty, 0);

  const c = state.checkout;
  let normalAfter = c.freeComp ? 0 : Math.max(0, Math.round(normalRaw * (c.discountRate ?? 1)) - (Number(c.reduceAmt) || 0));
  if (!c.freeComp && c.roundZero) normalAfter = Math.floor(normalAfter / 10) * 10;

  const totalSpentAll = tableTotalSpend(t);
  const minDiff = (!c.freeComp && isSingleSubBill && !c.splitMode && !c.waiveMinSpend && t.minSpend > totalSpentAll) ? (t.minSpend - totalSpentAll) : 0;
  const depositDeduct = (isSingleSubBill && !c.splitMode) ? (t.deposit || 0) : 0;
  const voucherDeduct = c.splitMode ? 0 : Math.min(normalAfter + minDiff, Number(c.voucherFace) || 0);
  const persistedPaid = c.splitMode ? 0 : (sb.partialPaid || 0) + (linkedT ? linkedT.subBills.reduce((s, x) => s + (x.partialPaid || 0), 0) : 0);

  const rawNet = normalAfter + minDiff - voucherDeduct - depositDeduct - persistedPaid;
  const depositRefund = (!c.freeComp && depositDeduct > (normalAfter + minDiff - voucherDeduct)) ? (depositDeduct - Math.max(0, normalAfter + minDiff - voucherDeduct)) : 0;
  const normalDue = Math.max(0, rawNet);
  const inUseBottle = state.lockers.find(x => x.occupied && x.inUseTable === t.id) || null;

  return { t, sb, isSingleSubBill, linkedT, activeItems, groupItems, groupDue, normalRaw, normalAfter, normalDue, minDiff, depositDeduct, voucherDeduct, persistedPaid, depositRefund, inUseBottle };
};

function setCustomDiscountInput(valStr) {
  const n = Number(valStr);
  if (!n || n <= 0 || n >= 100) return;
  const rate = n >= 10 ? n / 100 : n / 10;
  const floor = state.role === 'boss' ? 0.1 : 0.85;
  if (rate < floor) {
    showToast(`当前岗位最低折扣下限为 ${Math.round(floor * 100)} 折`, true);
    return;
  }
  triggerCheckoutRecalc(() => {
    state.checkout.freeComp = false;
    state.checkout.discountRate = Number(rate.toFixed(2));
  });
}

function setCustomReduceInput(valStr) {
  const amt = Math.max(0, Math.round(Number(valStr) || 0));
  if (state.role !== 'boss' && amt > 50) {
    showToast('非店主单笔手动减免上限 ¥50', true);
    return;
  }
  triggerCheckoutRecalc(() => {
    state.checkout.freeComp = false;
    state.checkout.reduceAmt = amt;
  });
}

renderCheckoutView = function () {
  const m = calcCheckoutMetrics();
  const c = state.checkout;
  const isBoss = state.role === 'boss';
  const hasBottle = m.activeItems.some(i => i.isBottle) || m.t.subBills.some(sb => sb.items.some(i => i.isBottle));
  const customDealLabel = c.freeComp
    ? '已免单 ▴'
    : (c.reduceAmt > 0 || ![1, 0.9, 0.85].includes(c.discountRate))
      ? `${c.discountRate < 1 ? Math.round(c.discountRate * 100) + '折' : ''}${c.reduceAmt > 0 ? '减¥' + c.reduceAmt : ''} ▴`
      : (c.showDealTray ? '收起 ▴' : '改价/免单 ▾');
  const customDealActive = c.freeComp || c.reduceAmt > 0 || ![1, 0.9, 0.85].includes(c.discountRate) || c.showDealTray;

  const b = m.inUseBottle;
  const origR = b ? (b.origRemain || b.remain || 6) : 0;
  const midOpts = b ? [4, 3, 2].filter(x => x < origR) : [];
  const remainOpts = b ? [0, ...midOpts, origR] : [];

  return `
    <div class="flex-1 flex flex-col overflow-hidden fade-in">
      <div class="px-5 pt-1 pb-2.5 pr-28 flex items-center justify-between gap-2 k63-bdr-b">
        <div class="flex items-center gap-2 min-w-0 flex-1">
          <button onclick="state.subScreen=null;renderApp();openTableDetail('${m.t.id}')" class="w-8 h-8 rounded-full btn-dark text-xs shrink-0">‹</button>
          <div class="min-w-0">
            <div class="text-sm font-semibold truncate">${m.t.id} 结账 ${!m.isSingleSubBill ? '· ' + m.sb.label : ''}</div>
            <div class="k63-fs-10 k63-txt-muted truncate">${m.linkedT ? `含联台 ${m.linkedT.id}` : !m.isSingleSubBill ? '独立结算本搭台，其余搭台保留在座' : '单桌结算'}</div>
          </div>
        </div>
        <button onclick="state.checkout.splitMode=!state.checkout.splitMode;state.checkout.splitSelected=[];renderApp()" class="k63-co-pill shrink-0 ${c.splitMode ? 'btn-silver' : 'btn-dark'}">按品分账</button>
      </div>

      <div class="flex-1 overflow-y-auto no-scrollbar px-5 py-3 space-y-3 pb-6">
        ${b ? `
          <div class="k63-co-wine space-y-2">
            <div class="flex items-center justify-between text-xs">
              <span class="font-medium k63-txt-bright">在饮存酒 · ${b.slot} ${b.wine}（原 ${origR} 成）</span>
              <span class="k63-fs-10 k63-txt-silver">离桌余量</span>
            </div>
            <div class="k63-grid-5">
              ${remainOpts.map(rv => {
                const label = rv === 0 ? '喝完' : rv === origR ? `原封${origR}成` : `剩${rv}成`;
                const on = c.wineRemainChoice === rv;
                return `<button onclick="state.checkout.wineRemainChoice=${rv};renderApp()" class="k63-co-pill font-mono-num ${on ? 'btn-silver' : 'btn-dark'}">${label}</button>`;
              }).join('')}
            </div>
          </div>` : ''}

        ${m.isSingleSubBill && m.t.linkedTo ? `
          <div class="p-3 rounded-xl card-metal flex items-center justify-between text-xs">
            <span class="k63-txt-silver">合并联台 ${m.t.linkedTo} 一起结清</span>
            <button onclick="triggerCheckoutRecalc(function(){state.checkout.includeLinked=!state.checkout.includeLinked})" class="k63-co-pill ${c.includeLinked ? 'btn-silver' : 'btn-dark'}">${c.includeLinked ? '已合并' : '仅结本桌'}</button>
          </div>` : ''}

        <div class="p-3.5 rounded-2xl card-metal space-y-2">
          <div class="k63-fs-11 k63-txt-muted flex justify-between">
            <span>${c.splitMode ? '勾选本次先结酒水（结后标已付留原桌）' : '未付明细'}</span>
            <span>${m.activeItems.length} 项</span>
          </div>
          ${m.activeItems.length ? m.activeItems.map(it => {
            const sel = c.splitSelected.includes(it.uid);
            return `
              <div onclick="${c.splitMode ? `toggleSplitPick('${it.uid}')` : ''}" class="py-1.5 flex items-center justify-between text-xs k63-bdr-b ${c.splitMode ? 'cursor-pointer' : ''}">
                <div class="flex items-center gap-2 min-w-0">
                  ${c.splitMode ? `<span class="w-4 h-4 rounded-full flex items-center justify-center k63-fs-10 ${sel ? 'btn-vapor' : 'btn-dark'}">${sel ? '✓' : ''}</span>` : ''}
                  <span class="truncate">${it.name} ×${it.qty}</span>
                  ${it.isGroupPkg ? '<span class="k63-tag-pill shrink-0">团购隔离</span>' : ''}
                </div>
                <span class="font-mono-num shrink-0">${fmt(it.price * it.qty)}</span>
              </div>`;
          }).join('') : '<div class="py-4 text-center text-xs k63-txt-dim">所有酒水均已付清</div>'}
        </div>

        ${m.groupDue > 0 ? `
          <div class="p-3.5 rounded-2xl card-crimson flex items-center justify-between gap-2">
            <div>
              <div class="text-xs font-medium k63-txt-bright">① 团购套餐专段（不参与整单折扣）</div>
              <div class="k63-fs-10 k63-txt-muted mt-0.5">核销后立即标已付，退出不丢账 · ${fmt(m.groupDue)}</div>
            </div>
            <button onclick="verifyGroupVouchersNow()" class="px-3 py-1.5 rounded-full btn-silver k63-fs-11 shrink-0">核销套餐券</button>
          </div>` : ''}

        <div class="p-3.5 rounded-2xl card-metal space-y-2.5 text-xs">
          <div class="flex items-center justify-between gap-1.5 flex-wrap">
            <span class="k63-txt-muted">单点优惠</span>
            <div class="flex items-center gap-1 flex-wrap">
              ${[{l:'无',r:1},{l:'9折',r:0.9},{l:'85折',r:0.85}].map(d => `<button onclick="triggerCheckoutRecalc(function(){state.checkout.freeComp=false;state.checkout.discountRate=${d.r};if(${d.r}===1)state.checkout.reduceAmt=0;})" class="k63-co-pill ${(!c.freeComp && c.discountRate===d.r && (d.r!==1 || c.reduceAmt===0)) ? 'btn-silver' : 'btn-dark'}">${d.l}</button>`).join('')}
              <button onclick="triggerCheckoutRecalc(function(){state.checkout.roundZero=!state.checkout.roundZero})" class="k63-co-pill ${c.roundZero ? 'btn-silver' : 'btn-dark'}">抹零</button>
              <button onclick="state.checkout.showDealTray=!state.checkout.showDealTray;renderApp()" class="k63-co-pill ${customDealActive ? 'btn-silver' : 'btn-dark'}">${customDealLabel}</button>
            </div>
          </div>

          ${c.showDealTray ? `
            <div class="k63-co-deal space-y-2.5 fade-in">
              <div class="flex items-center justify-between k63-fs-10 k63-txt-muted">
                <span>深折 / 招待免单</span>
                <span>${isBoss ? '店主无折扣下限 · 全量记风控' : '当前岗位最低 85 折'}</span>
              </div>
              <div class="flex items-center gap-1 flex-wrap">
                ${[{l:'8折',r:0.8},{l:'75折',r:0.75},{l:'7折',r:0.7}].map(d => `
                  <button onclick="${isBoss ? `triggerCheckoutRecalc(function(){state.checkout.freeComp=false;state.checkout.discountRate=${d.r}})` : `showToast('当前岗位最低 85 折，深折请找店主', true)`}" class="k63-co-pill font-mono-num ${(!c.freeComp && c.discountRate===d.r) ? 'btn-silver' : 'btn-dark'} ${!isBoss ? 'opacity-45' : ''}">${d.l}</button>
                `).join('')}
                <input type="text" inputmode="decimal" placeholder="自填折" onchange="setCustomDiscountInput(this.value)" class="k63-co-in-sm font-mono-num outline-none" />
                ${isBoss ? `<button onclick="triggerCheckoutRecalc(function(){state.checkout.freeComp=!state.checkout.freeComp})" class="k63-co-pill ${c.freeComp ? 'btn-vapor' : 'k63-danger-soft'}">${c.freeComp ? '✓ 免单' : '老板免单'}</button>` : ''}
              </div>
              <div class="flex items-center gap-1.5 flex-wrap pt-1.5 k63-bdr-t">
                ${[20, 50, 100].map(v => `
                  <button onclick="setCustomReduceInput(${c.reduceAmt===v ? 0 : v})" class="k63-co-pill font-mono-num ${(!c.freeComp && c.reduceAmt===v) ? 'btn-silver' : 'btn-dark'}">减 ¥${v}</button>
                `).join('')}
                <input type="text" inputmode="decimal" value="${c.reduceAmt > 0 ? c.reduceAmt : ''}" placeholder="手输立减(元)" onchange="setCustomReduceInput(this.value)" class="k63-co-in font-mono-num flex-1 min-w-0 outline-none" />
              </div>
            </div>` : ''}

          ${(c.freeComp || c.reduceAmt > 0 || c.discountRate < 1) ? `
            <div class="flex justify-between k63-txt-silver">
              <span>优惠让利${c.freeComp ? '（老板招待免单）' : ''}</span>
              <span class="font-mono-num">−${fmt(Math.max(0, m.normalRaw - m.normalAfter))}</span>
            </div>` : ''}

          ${m.minDiff > 0 ? `
            <div class="flex items-center justify-between k63-txt-danger">
              <span>未达低消补差</span>
              <div class="flex items-center gap-2">
                <span class="font-mono-num">+${fmt(m.minDiff)}</span>
                <button onclick="triggerCheckoutRecalc(function(){state.checkout.waiveMinSpend=true})" class="k63-co-pill btn-dark">免补</button>
              </div>
            </div>` : ''}

          ${!c.splitMode ? `
            <div class="flex items-center justify-between pt-2 k63-bdr-t">
              <span class="k63-txt-muted">${c.voucherFace > 0 ? `${c.voucherPlatform}代金券 ×${c.voucherCount}（实记 ${fmt(c.voucherPaid)}）` : '团购代金券（如 68 代 100）'}</span>
              <button onclick="openGrouponVoucherModal()" class="k63-fs-11 ${c.voucherFace > 0 ? 'k63-txt-danger font-mono-num' : 'k63-txt-silver underline'}">${c.voucherFace > 0 ? '−' + fmt(m.voucherDeduct) + ' · 改 ›' : '抵扣 ›'}</button>
            </div>` : ''}

          ${m.depositDeduct > 0 ? `<div class="flex justify-between k63-txt-silver"><span>预订预收定金抵消</span><span class="font-mono-num">−${fmt(m.depositDeduct)}</span></div>` : ''}
          ${m.depositRefund > 0 ? `<div class="flex justify-between k63-txt-danger"><span>定金超出消费 · 需退还客人</span><span class="font-mono-num">${fmt(m.depositRefund)}</span></div>` : ''}
          ${m.persistedPaid > 0 ? `<div class="flex justify-between k63-txt-silver"><span>本单已分开实收（落库留痕）</span><span class="font-mono-num">−${fmt(m.persistedPaid)}</span></div>` : ''}

          ${!c.splitMode && m.normalDue > 0 ? `
            <div class="flex items-center justify-between pt-2 k63-bdr-t">
              <span class="k63-txt-muted">分开收（现金+扫码混合）</span>
              <button onclick="openSplitTenderModal(${m.normalDue})" class="k63-fs-11 k63-txt-silver underline">先收一部分</button>
            </div>` : ''}
        </div>

        ${hasBottle ? `
          <button onclick="quickBottleCheckInFromTable('${m.t.id}')" class="w-full p-3 rounded-2xl btn-dark flex items-center justify-between text-xs">
            <span>本桌新开整瓶酒 · 顺手登记余酒存柜</span><span class="k63-txt-silver">存酒 ›</span>
          </button>` : ''}
      </div>

      <div class="p-4 k63-bdr-t bg-[#0B0B10] space-y-3 ${c.recalcBusy ? 'k63-co-busy' : ''}">
        <div class="flex items-baseline justify-between">
          <span class="text-xs k63-txt-muted">${c.recalcBusy ? '正在重算后端应付…' : m.groupDue > 0 ? '请先核销团购套餐券 · 单点应收' : c.freeComp ? '老板招待免单 · 记风控审计' : m.normalDue === 0 ? '已全额抵清 · 直接结清离桌' : '本笔应收'}</span>
          <span class="font-mono-num text-2xl font-medium silver-text">${fmt(m.normalDue)}</span>
        </div>
        ${m.normalDue === 0 && !c.splitMode && m.groupDue === 0 ? `
          <button onclick="payNormal('${c.freeComp ? '老板免单' : '抵扣结清'}', 'wx', 0)" class="w-full py-3 rounded-full btn-vapor text-xs">${c.freeComp ? '确认老板免单结清（¥0 · 自动落审计）' : '确认 ¥0 结清并恢复空台'}</button>
        ` : `
          <div class="k63-pay-grid4 text-xs">
            <button onclick="payNormal('现金', 'cash', ${m.normalDue})" class="py-3 rounded-full btn-dark">现金</button>
            <button onclick="openCreditSignerModal(${m.normalDue})" class="py-3 rounded-full btn-dark">签单</button>
            <button onclick="openMemberSheet('pay', ${m.normalDue}, '${m.t.id}')" class="py-3 rounded-full btn-dark">会员卡</button>
            <button onclick="openWhiteQrPaymentModal(${m.normalDue})" class="py-3 rounded-full btn-vapor">收款码</button>
          </div>`}
      </div>
    </div>`;
};

function openGrouponVoucherModal() {
  const c = state.checkout;
  window._gvPlat = c.voucherPlatform || '美团';
  window._gvPresets = [
    { id: 'v100', title: '68 代 100 代金券', face: 100, paid: 68 },
    { id: 'v200', title: '132 代 200 代金券', face: 200, paid: 132 },
    { id: 'manual', title: '手填任意代金券', face: 100, paid: 78 }
  ];
  window._gvPick = 'v100';
  window._gvCnt = c.voucherCount > 0 ? c.voucherCount : 1;
  window._gvManualFace = 100;
  window._gvManualPaid = 78;
  window._gvCode = '';

  const draw = () => {
    const cur = window._gvPresets.find(x => x.id === window._gvPick) || window._gvPresets[0];
    const face = cur.id === 'manual' ? (Number(window._gvManualFace) || 0) : cur.face;
    const paid = cur.id === 'manual' ? (Number(window._gvManualPaid) || 0) : cur.paid;
    const totalFace = face * window._gvCnt;
    const totalPaid = paid * window._gvCnt;
    renderOverlay(`
      <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
        <div onclick="closeOverlay()" class="absolute inset-0 k63-modal-backdrop"></div>
        <div class="relative sheet-up k63-sheet-box p-5 pb-7 space-y-3.5">
          <div class="flex items-center justify-between">
            <div>
              <div class="text-sm font-semibold k63-txt-bright">核销团购代金券</div>
              <div class="k63-fs-10 k63-txt-muted mt-0.5">请先在平台商家后台验券 · 券面超额部分不找零</div>
            </div>
            <button onclick="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
          </div>
          <div class="grid grid-cols-3 gap-1.5 text-xs">
            ${['美团', '抖音', '大众点评'].map(p => `<button onclick="window._gvPlat='${p}';window._redrawGv()" class="py-2 rounded-full ${window._gvPlat===p ? 'btn-silver' : 'btn-dark'}">${p}</button>`).join('')}
          </div>
          <div class="space-y-1.5">
            ${window._gvPresets.map(p => `
              <button onclick="window._gvPick='${p.id}';window._redrawGv()" class="w-full p-3 rounded-xl text-left text-xs flex items-center justify-between ${window._gvPick===p.id ? 'btn-silver' : 'btn-dark'}">
                <span class="font-medium">${p.title}</span>
                <span class="font-mono-num">抵 ¥${p.face} · 记实收 ¥${p.paid}</span>
              </button>`).join('')}
          </div>
          ${window._gvPick === 'manual' ? `
            <div class="grid grid-cols-2 gap-2">
              <input type="text" inputmode="decimal" value="${window._gvManualFace}" oninput="window._gvManualFace=this.value" placeholder="抵扣面额(元)" class="k63-co-in-lg font-mono-num outline-none" />
              <input type="text" inputmode="decimal" value="${window._gvManualPaid}" oninput="window._gvManualPaid=this.value" placeholder="平台实收(元)" class="k63-co-in-lg font-mono-num outline-none" />
            </div>` : ''}
          <div class="flex items-center justify-between py-1">
            <span class="text-xs k63-txt-muted">叠加张数</span>
            <div class="flex items-center gap-3">
              <button onclick="window._gvCnt=Math.max(1,window._gvCnt-1);window._redrawGv()" class="w-8 h-8 rounded-full btn-dark font-mono-num">−</button>
              <span class="font-mono-num text-sm">${window._gvCnt} 张</span>
              <button onclick="window._gvCnt=Math.min(9,window._gvCnt+1);window._redrawGv()" class="w-8 h-8 rounded-full btn-silver font-mono-num">+</button>
            </div>
          </div>
          <input type="text" value="${window._gvCode}" oninput="window._gvCode=this.value" placeholder="券码后 4 位或备注（手填券必进风控审计）" class="w-full k63-co-in-lg text-xs outline-none" />
          <div class="flex gap-2">
            ${c.voucherFace > 0 ? `<button onclick="triggerCheckoutRecalc(function(){state.checkout.voucherFace=0;state.checkout.voucherPaid=0;state.checkout.voucherCount=0;});closeOverlay()" class="px-4 py-3 rounded-full k63-danger-soft text-xs shrink-0">取消用券</button>` : ''}
            <button onclick="commitGrouponVoucher(${totalFace}, ${totalPaid})" class="flex-1 py-3 rounded-full btn-vapor text-xs">确认抵扣 ${fmt(totalFace)}（实记 ${fmt(totalPaid)}）</button>
          </div>
        </div>
      </div>`);
  };
  window._redrawGv = draw;
  draw();
}

function commitGrouponVoucher(totalFace, totalPaid) {
  if (totalFace <= 0) { showToast('请填写有效代金券面额', true); return; }
  closeOverlay();
  triggerCheckoutRecalc(() => {
    state.checkout.voucherPlatform = window._gvPlat;
    state.checkout.voucherFace = totalFace;
    state.checkout.voucherPaid = totalPaid;
    state.checkout.voucherCount = window._gvCnt;
  });
  showToast(`已登记 ${window._gvPlat}代金券抵扣 ${fmt(totalFace)}`);
}

// 包装结清：在饮存酒按确认余量落柜（绝不静默复活原余量），代金券实收与免单落审计
const _origFinalizeAfterPay = finalizeTableAfterPay;
finalizeTableAfterPay = function (m, method, ch, paidNow, isCredit) {
  const c = state.checkout || {};
  if (!c.splitMode && m.inUseBottle) {
    const b = m.inUseBottle;
    const origR = b.origRemain || b.remain || 6;
    const nextR = c.wineRemainChoice == null ? 0 : c.wineRemainChoice;
    b.inUseTable = '';
    delete b.origRemain;
    if (nextR <= 0) {
      b.occupied = false;
      b.remain = 0;
      state.auditLogs.unshift({ type: 'wine', title: `${m.t.id} 离桌存酒核销 · ${b.slot} ${b.wine} 喝完归零`, sub: `原余 ${origR} 成 → 0 成清柜 · ${state.currentStaff}` });
    } else {
      b.remain = nextR;
      state.auditLogs.unshift({ type: 'wine', title: `${m.t.id} 离桌余酒回柜 · ${b.slot} ${b.wine} 剩 ${nextR} 成`, sub: `原余 ${origR} 成 → 回存 ${nextR} 成 · ${state.currentStaff}` });
    }
  }
  if (!c.splitMode && c.voucherPaid > 0) {
    adjustRevenue('group', c.voucherPaid, 0);
  }
  if (!c.splitMode && c.freeComp) {
    state.auditLogs.unshift({ type: 'discount', title: `${m.t.id} 老板招待整单免单 · 让利 ${fmt(m.normalRaw)}`, sub: `${state.currentStaff} · 已落风控留痕` });
  }
  _origFinalizeAfterPay(m, method, ch, paidNow, isCredit);
};

// ---------- C. 会员储值：手机号脱敏 + 扣卡防内鬼核验 + 店主专属冻结/退卡退本金 ----------
function openMemberSheet(mode, due, tableId) {
  initV611State();
  v63ClearArm();
  const ui = {
    mode: mode || 'manage',
    due: Number(due) || 0,
    table: tableId || '',
    q: '',
    searched: false,
    hits: [],
    picked: null,
    verifyInput: '',
    verified: false,
    showTx: false,
    showRefundBox: false,
    refundCh: 'wx',
    name: '',
    amount: '500',
    gift: '50',
    method: 'wx'
  };

  const searchNow = () => {
    const k = (ui.q || '').trim();
    if (k.length < 4) {
      showToast('请输入手机号或后 4 位（禁止无条件拉全店明文卡表）', true);
      return;
    }
    const list = state.members.filter(m => !m.refunded && (k.length === 11 ? m.phone === k : m.phone.endsWith(k)));
    ui.searched = true;
    ui.hits = list;
    ui.picked = list.length === 1 ? list[0] : null;
    ui.verified = state.role === 'boss' || k.length === 11;
    ui.verifyInput = '';
    ui.showTx = false;
    ui.showRefundBox = false;
    v63ClearArm();
    draw();
  };

  const draw = () => {
    const paying = ui.mode === 'pay';
    const isBoss = state.role === 'boss';
    const p = ui.picked;
    const take = p ? Math.min(p.balance, ui.due) : 0;
    const tiers = (state.shopRules && state.shopRules.topupTiers) || [
      { principal: 500, gift: 50, tag: '热选' },
      { principal: 1000, gift: 150, tag: '主推' },
      { principal: 2000, gift: 400, tag: 'VIP' }
    ];

    renderOverlay(`
      <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
        <div onclick="v63ClearArm();closeOverlay()" class="absolute inset-0 k63-modal-backdrop"></div>
        <div class="relative sheet-up k63-sheet-box p-5 pb-7 space-y-3">
          <div class="flex items-center justify-between">
            <div>
              <div class="text-sm font-semibold k63-txt-bright">${paying ? '会员卡扣款 · 应收 ' + fmt(ui.due) : '会员储值与卡务'}</div>
              <div class="k63-fs-10 k63-txt-muted mt-0.5">${paying ? '先扣本金再扣赠金 · 非店主搜尾号须核对号段防盗刷' : isBoss ? '店主可查全号、撤回误充、冻结挂失或退还剩余本金' : '非店主手机号自动脱敏 · 赠金仅限门店预设档位'}</div>
            </div>
            <button onclick="v63ClearArm();closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
          </div>

          <div class="flex items-center gap-2">
            <input type="text" inputmode="numeric" maxlength="11" value="${ui.q}" oninput="window._mbSetQ(this.value)" placeholder="输入 11 位手机号或后 4 位（试填 8842）" class="flex-1 k63-co-in-lg font-mono-num outline-none" />
            <button onclick="window._mbTry8842()" class="k63-co-pill btn-dark shrink-0">试填8842</button>
            <button onclick="window._mbSearch()" class="px-4 py-2.5 rounded-full text-xs ${ui.q.trim().length >= 4 ? 'btn-silver' : 'btn-dark'} shrink-0">查卡</button>
          </div>

          ${ui.searched && ui.hits.length > 1 && !p ? `
            <div class="space-y-1.5">
              <div class="k63-fs-10 k63-txt-muted px-1">尾号命中 ${ui.hits.length} 位熟客（${isBoss ? '店主显全号' : '店员视角已脱敏'}）</div>
              ${ui.hits.map(c => `
                <button onclick="window._mbPick('${c.id}')" class="w-full py-2.5 px-3.5 rounded-xl btn-dark text-left text-xs flex items-center justify-between">
                  <span>${c.name} · <span class="font-mono-num">${maskMemberPhone(c.phone)}</span></span>
                  <span class="font-mono-num k63-txt-silver">余 ${fmt(c.balance)} ›</span>
                </button>`).join('')}
            </div>` : ''}

          ${ui.searched && ui.hits.length === 0 ? `
            <div class="py-3 text-center text-xs k63-txt-muted">未查到在用会员卡（建新卡请输入完整 11 位手机号直接充值）</div>` : ''}

          ${p ? `
            <div class="p-3.5 rounded-2xl card-metal flex items-center justify-between gap-2">
              <div class="min-w-0">
                <div class="flex items-center gap-1.5">
                  <span class="text-xs font-semibold k63-txt-bright">${p.name}</span>
                  <span class="font-mono-num text-xs k63-txt-silver">${maskMemberPhone(p.phone)}</span>
                  ${p.frozen ? '<span class="k63-mb-frozen">已冻结</span>' : ''}
                </div>
                <div class="k63-fs-10 k63-txt-muted mt-1 font-mono-num">剩余本金 ${fmt(p.principal)} · 赠金 ${fmt(p.gift)} · 累充 ${fmt(p.totalTopup)}</div>
              </div>
              <div class="text-right shrink-0">
                <div class="k63-fs-10 k63-txt-muted">卡余额</div>
                <div class="font-mono-num text-lg font-medium silver-text">${fmt(p.balance)}</div>
              </div>
            </div>

            ${paying ? `
              ${p.frozen ? `
                <div class="p-3 rounded-xl k63-danger-soft text-xs text-center">此卡已被店主冻结挂失 · 禁止扣卡消费</div>
              ` : `
                ${!ui.verified ? `
                  <div class="k63-mb-box space-y-2">
                    <div class="k63-fs-11 k63-txt-silver">防盗刷核验：请客人现报完整 11 位手机号（防收银凭尾号偷扣沉睡卡）</div>
                    <div class="flex items-center gap-2">
                      <input type="text" inputmode="numeric" maxlength="11" value="${ui.verifyInput}" oninput="window._mbVerifyIn(this.value)" placeholder="输入客人现报的完整 11 位手机号" class="flex-1 k63-co-in font-mono-num outline-none" />
                      <button onclick="window._mbCheckVerify()" class="px-3.5 py-1.5 rounded-full btn-silver text-xs">核验</button>
                    </div>
                  </div>` : `<div class="k63-fs-10 k63-txt-silver px-1">✓ 持卡人完整手机号已核验 · 扣卡流水实时同步老板风控</div>`}
                ${p.balance < ui.due ? `
                  <div class="flex items-center justify-between px-1 k63-fs-10">
                    <span class="k63-txt-danger">卡余额不足整单：本次先扣 ${fmt(take)}，余 ${fmt(ui.due - take)} 换其他方式</span>
                    <button onclick="window._mbSwitchMode('manage')" class="k63-txt-silver underline shrink-0">先充值 ›</button>
                  </div>` : ''}
                <button onclick="window._mbCommitPay()" class="w-full py-3 rounded-full text-xs ${(ui.verified && take > 0) ? 'btn-vapor' : 'btn-dark opacity-50'}">${!ui.verified ? '请先完成持卡人核验' : take > 0 ? '确认扣卡 ' + fmt(take) : '卡内无可用余额'}</button>
              `}
            ` : `
              <!-- 管理态：充值快捷档 -->
              <div class="space-y-2">
                <div class="k63-fs-10 k63-txt-muted px-1">快捷储值（${ui.table ? '归属 ' + ui.table + ' 桌' : '吧台直充'} · 本金计入 ${state.currentStaff} 业绩）</div>
                <div class="grid ${tiers.length === 4 ? 'grid-cols-2' : 'grid-cols-3'} gap-1.5">
                  ${tiers.map(tr => `
                    <button onclick="window._mbPickTier(${tr.principal},${tr.gift})" class="py-2 px-2 rounded-xl font-mono-num k63-fs-11 truncate ${Number(ui.amount)===tr.principal ? 'btn-silver' : 'btn-dark'}">${tr.principal}${tr.gift > 0 ? '送' + tr.gift : ''}</button>
                  `).join('')}
                </div>
                <div class="grid grid-cols-3 gap-1.5 text-xs">
                  ${[{id:'wx',l:'微信'},{id:'ali',l:'支付宝'},{id:'cash',l:'现金'}].map(m => `<button onclick="window._mbSetMethod('${m.id}')" class="py-2 rounded-full ${ui.method===m.id ? 'btn-silver' : 'btn-dark'}">${m.l}</button>`).join('')}
                </div>
                <button onclick="window._mbCommitTopup()" class="w-full py-3 rounded-full btn-vapor text-xs">确认充值 +${fmt(Number(ui.amount)||0)}${Number(ui.gift)>0 ? '（送 '+fmt(Number(ui.gift))+'）' : ''}</button>
              </div>

              <!-- 充值流水与两步撤回 -->
              <div class="space-y-1.5 pt-1 k63-bdr-t">
                <div onclick="window._mbToggleTx()" class="flex items-center justify-between px-1 k63-fs-11 cursor-pointer">
                  <span class="k63-txt-muted">充值流水（${p.txns.length} 笔）</span>
                  <span class="k63-txt-silver">${ui.showTx ? '收起 ▴' : '查看 / 撤回 ›'}</span>
                </div>
                ${ui.showTx ? `
                  <div class="k63-mb-tx-scroll space-y-1">
                    ${p.txns.length ? p.txns.map(tx => {
                      const undoArmed = v63IsArmed('mb_undo_' + tx.id);
                      return `
                        <div class="py-1.5 k63-bdr-b flex items-center justify-between gap-2 k63-fs-11">
                          <div class="min-w-0">
                            <div class="font-mono-num ${tx.undone ? 'k63-txt-dim' : 'k63-txt-bright'}">充 +${fmt(tx.principal)}${tx.gift ? ' · 送 ' + fmt(tx.gift) : ''}${tx.undone ? '（已撤回）' : ''}</div>
                            <div class="k63-fs-10 k63-txt-dim truncate">${tx.at} · ${tx.method} · ${tx.staff}</div>
                          </div>
                          ${(!tx.undone && isBoss) ? `
                            <button onclick="window._mbUndoTx('${tx.id}')" class="k63-co-pill shrink-0 ${undoArmed ? 'k63-tap-armed' : 'k63-danger-soft'}">${undoArmed ? '再点确认撤回' : '撤回'}</button>
                          ` : ''}
                        </div>`;
                    }).join('') : '<div class="py-3 text-center k63-fs-10 k63-txt-dim">暂无流水</div>'}
                  </div>` : ''}
              </div>

              <!-- 店主专属：冻结挂失 & 退卡退本金（赠金清零） -->
              ${isBoss ? `
                <div class="pt-2 k63-bdr-t space-y-2">
                  <div class="flex items-center justify-between">
                    <span class="k63-fs-10 k63-txt-muted">店主卡务安全（写风控日志）</span>
                    <div class="flex items-center gap-1.5">
                      <button onclick="window._mbToggleFreeze()" class="k63-co-pill btn-dark">${p.frozen ? '解冻恢复此卡' : '冻结挂失'}</button>
                      ${p.principal > 0 ? `<button onclick="window._mbToggleRefundBox()" class="k63-co-pill k63-danger-soft">${ui.showRefundBox ? '收起退卡' : '退卡退本金'}</button>` : ''}
                    </div>
                  </div>
                  ${ui.showRefundBox && p.principal > 0 ? `
                    <div class="k63-co-wine space-y-2 fade-in">
                      <div class="k63-fs-11 k63-txt-bright">仅退剩余实充本金 <span class="font-mono-num font-semibold">${fmt(p.principal)}</span>，账面赠金 <span class="font-mono-num">${fmt(p.gift)}</span> 自动清零销卡</div>
                      <div class="grid grid-cols-3 gap-1.5 text-xs">
                        ${[{id:'wx',l:'退微信'},{id:'ali',l:'退支付宝'},{id:'cash',l:'退现金'}].map(ch => `<button onclick="window._mbSetRefundCh('${ch.id}')" class="py-1.5 rounded-full ${ui.refundCh===ch.id ? 'btn-silver' : 'btn-dark'}">${ch.l}</button>`).join('')}
                      </div>
                      <button onclick="window._mbCommitRefundCard()" class="w-full py-2.5 rounded-full text-xs ${v63IsArmed('mb_refund_card') ? 'k63-tap-armed' : 'btn-vapor'}">${v63IsArmed('mb_refund_card') ? '再点一次确认退本金 ' + fmt(p.principal) + ' 并销卡' : '退还本金 ' + fmt(p.principal) + ' 并清零赠金'}</button>
                    </div>` : ''}
                </div>` : ''}
            `}
          ` : ''}
        </div>
      </div>`);
  };

  window._mbSetQ = v => { ui.q = v; ui.searched = false; ui.picked = null; };
  window._mbTry8842 = () => { ui.q = '8842'; searchNow(); };
  window._mbSearch = searchNow;
  window._mbPick = id => {
    ui.picked = state.members.find(x => x.id === id) || null;
    ui.verified = state.role === 'boss';
    ui.verifyInput = '';
    draw();
  };
  window._mbVerifyIn = v => { ui.verifyInput = v.trim(); };
  window._mbCheckVerify = () => {
    if (!ui.picked) return;
    const v = ui.verifyInput;
    if (v === ui.picked.phone) {
      ui.verified = true;
      showToast('持卡人完整手机号核验通过');
      draw();
    } else {
      showToast('完整 11 位手机号不匹配，请与客人当面核对', true);
    }
  };
  window._mbSwitchMode = m => { ui.mode = m; draw(); };
  window._mbPickTier = (pri, gif) => { ui.amount = String(pri); ui.gift = String(gif); draw(); };
  window._mbSetMethod = m => { ui.method = m; draw(); };
  window._mbToggleTx = () => { ui.showTx = !ui.showTx; draw(); };
  window._mbToggleFreeze = () => {
    if (!ui.picked) return;
    ui.picked.frozen = !ui.picked.frozen;
    state.auditLogs.unshift({ type: 'member', title: `会员卡${ui.picked.frozen ? '冻结挂失' : '解冻恢复'} · ${ui.picked.name}（${ui.picked.phone}）`, sub: `店主 ${state.currentStaff} 操作` });
    showToast(ui.picked.frozen ? '已冻结该会员卡，禁止扣卡' : '已解除冻结恢复正常使用');
    draw();
  };
  window._mbToggleRefundBox = () => { ui.showRefundBox = !ui.showRefundBox; v63ClearArm(); draw(); };
  window._mbSetRefundCh = ch => { ui.refundCh = ch; draw(); };
  window._mbUndoTx = txId => {
    const tx = ui.picked && ui.picked.txns.find(x => x.id === txId);
    if (!tx || tx.undone) return;
    v63TapGuard('mb_undo_' + txId, draw, () => {
      if (ui.picked.principal < tx.principal || ui.picked.gift < tx.gift) {
        showToast('卡内剩余本金或赠金已消费，不足整笔撤回，请用退卡退剩余本金', true);
        return;
      }
      tx.undone = true;
      ui.picked.principal -= tx.principal;
      ui.picked.gift -= tx.gift;
      ui.picked.balance = ui.picked.principal + ui.picked.gift;
      state.dashboardData.today.cardTopup = Math.max(0, (state.dashboardData.today.cardTopup || 0) - tx.principal);
      state.auditLogs.unshift({ type: 'member', title: `撤回会员充值 −${fmt(tx.principal)}（扣回赠金 ${fmt(tx.gift)}）`, sub: `${ui.picked.name} · 店主 ${state.currentStaff}` });
      showToast(`已撤回充值 ${fmt(tx.principal)}`);
      renderApp();
      draw();
    });
  };
  window._mbCommitTopup = () => {
    const p = ui.picked;
    if (!p) return;
    const pri = Math.max(0, Number(ui.amount) || 0);
    const gif = Math.max(0, Number(ui.gift) || 0);
    if (pri <= 0) return;
    p.principal += pri;
    p.gift += gif;
    p.balance = p.principal + p.gift;
    p.totalTopup += pri;
    const mLabel = ui.method === 'cash' ? '现金' : ui.method === 'ali' ? '支付宝' : '微信';
    p.txns.unshift({ id: uid(), at: '刚刚', principal: pri, gift: gif, method: mLabel, staff: state.currentStaff, table: ui.table || '吧台', undo: false, undone: false });
    state.dashboardData.today.cardTopup = (state.dashboardData.today.cardTopup || 0) + pri;
    if (ui.method === 'cash') state.dashboardData.today.cashRev += pri;
    if (gif > 0) state.auditLogs.unshift({ type: 'topupGift', title: `带赠金会员充值 · 充 ${fmt(pri)} 送 ${fmt(gif)}`, sub: `${p.name} · ${mLabel} · ${state.currentStaff}` });
    showToast(`已充值 +${fmt(pri)}${gif ? ' 送 ' + fmt(gif) : ''}`);
    if (due > 0) ui.mode = 'pay';
    renderApp();
    draw();
  };
  window._mbCommitPay = () => {
    const p = ui.picked;
    if (!p || p.frozen || !ui.verified) return;
    const take = Math.min(p.balance, ui.due);
    if (take <= 0) return;
    const fromPri = Math.min(p.principal, take);
    const fromGif = take - fromPri;
    p.principal -= fromPri;
    p.gift -= fromGif;
    p.balance = p.principal + p.gift;
    state.dashboardData.today.cardSpend = (state.dashboardData.today.cardSpend || 0) + take;
    if (take >= 300) {
      state.auditLogs.unshift({ type: 'memberPay', title: `大额会员卡扣款 ${fmt(take)}（本金 ${fmt(fromPri)} + 赠金 ${fmt(fromGif)}）`, sub: `${p.name} · ${ui.table || '吧台'} · ${state.currentStaff}` });
    }
    closeOverlay();
    if (take >= ui.due) {
      const m = calcCheckoutMetrics();
      finalizeTableAfterPay(m, `会员卡（${p.name}）`, 'member', take, false);
      showToast(`会员卡扣款 ${fmt(take)} 结清成功（会员消费单列，不虚增现金实收）`);
    } else {
      const m = calcCheckoutMetrics();
      m.sb.partialPaid = (m.sb.partialPaid || 0) + take;
      renderApp();
      showToast(`已从会员卡先扣 ${fmt(take)}，剩余 ${fmt(ui.due - take)} 请选其他方式补齐`);
    }
  };
  window._mbCommitRefundCard = () => {
    const p = ui.picked;
    if (!p || p.principal <= 0) return;
    v63TapGuard('mb_refund_card', draw, () => {
      const refPri = p.principal;
      const clrGif = p.gift;
      if (ui.refundCh === 'cash') state.shift.cashRefunds += refPri;
      p.principal = 0;
      p.gift = 0;
      p.balance = 0;
      p.refunded = true;
      state.auditLogs.unshift({ type: 'memberRefund', title: `会员退卡销户 · 退还剩余本金 ${fmt(refPri)}（清零赠金 ${fmt(clrGif)}）`, sub: `${p.name}（${p.phone}）· 店主 ${state.currentStaff}` });
      closeOverlay();
      renderApp();
      showToast(`已退还 ${p.name} 剩余本金 ${fmt(refPri)}，赠金 ${fmt(clrGif)} 已清零销户`);
    });
  };

  draw();
}

// ---------- D. 8 处高危资金动作原生两步确认（首点变红警，3 秒自动复位，零系统弹窗） ----------
openOrderDetailModal = function (oid) {
  const o = state.orders.find(x => x.id === oid);
  if (!o) return;
  const canSwitchChannel = !o.reversed && o.tag !== '签单' && o.channel !== 'group' && o.channel !== 'member';
  const draw = () => {
    const armed = v63IsArmed('rev_' + o.id);
    renderOverlay(`
      <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
        <div onclick="v63ClearArm();closeOverlay()" class="absolute inset-0 k63-modal-backdrop"></div>
        <div class="relative sheet-up k63-sheet-box p-5 pb-7 space-y-4">
          <div class="flex items-center justify-between">
            <div><div class="font-display text-base font-semibold">${o.table} 订单详情</div><div class="k63-fs-11 k63-txt-muted">${o.time} · ${o.pay} · ${o.staff}</div></div>
            <button onclick="v63ClearArm();closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
          </div>
          <div class="p-3.5 rounded-2xl card-metal space-y-2 text-xs">
            ${o.lines.map(l => `<div class="flex justify-between"><span>${l.name} ×${l.qty}</span><span class="font-mono-num">${fmt(l.price * l.qty)}</span></div>`).join('')}
            <div class="pt-2 k63-bdr-t flex justify-between font-semibold"><span>实结金额</span><span class="font-mono-num">${fmt(o.total)}</span></div>
          </div>
          ${canSwitchChannel ? `
            <div class="space-y-1.5">
              <div class="k63-fs-10 k63-txt-muted">原位改收款方式（手滑点错现金/微信时直改，已走线上通道款后端自动锁改）</div>
              <div class="grid grid-cols-3 gap-2 text-xs">
                ${[{k:'wx',l:'微信支付'},{k:'ali',l:'支付宝'},{k:'cash',l:'现金'}].map(ch => `
                  <button onclick="changeOrderChannel('${o.id}','${ch.k}','${ch.l}')" class="py-2 rounded-full ${o.channel===ch.k ? 'btn-silver' : 'btn-dark'}">${ch.l}</button>
                `).join('')}
              </div>
            </div>` : ''}
          ${!o.reversed ? `
            <button onclick="v63TapGuard('rev_${o.id}', window._redrawOd, function(){ reverseOrderInPlace('${o.id}'); })" class="w-full py-3 rounded-full text-xs ${armed ? 'k63-tap-armed' : 'k63-danger-soft'}">
              ${armed ? '再点一次确认原位全退 ' + fmt(o.total) + '（不可撤销）' : '原位全退冲回（按原渠道扣实收 · 不回桌台）'}
            </button>` : `<div class="text-center text-xs k63-txt-danger">该单已冲回并写入风控审计</div>`}
        </div>
      </div>`);
  };
  window._redrawOd = draw;
  draw();
};

openShiftCloseModal = function () {
  const activeCnt = state.tables.filter(t => ['occupied', 'precheck', 'claim'].includes(t.status)).length;
  const cashExp = state.expenses.filter(e => e.isCash).reduce((s, e) => s + e.amt, 0);
  const expectedCash = state.shift.pettyCash + state.dashboardData.today.cashRev - state.shift.cashRefunds - cashExp;
  if (window._blindCashInput === undefined) window._blindCashInput = '';
  const draw = () => {
    const armed = v63IsArmed('shift_close');
    renderOverlay(`
      <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
        <div onclick="v63ClearArm();closeOverlay()" class="absolute inset-0 k63-modal-backdrop"></div>
        <div class="relative sheet-up k63-sheet-box p-5 pb-7 space-y-4">
          <div class="flex items-center justify-between">
            <div>
              <div class="text-sm font-semibold">交班盲盘对账</div>
              <div class="k63-fs-10 k63-txt-muted mt-0.5">录入实点前严格隐藏应有现金 · 防止凑数平账</div>
            </div>
            <button onclick="v63ClearArm();closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
          </div>
          <div class="p-3 rounded-xl card-metal text-xs space-y-1.5">
            <div class="flex justify-between"><span class="k63-txt-muted">在座未结桌台（自动结转下一班）</span><span class="font-mono-num">${activeCnt} 桌 · ${fmt(totalActiveUnpaid())}</span></div>
            <div class="flex justify-between"><span class="k63-txt-muted">备用金 / 现金退款 / 现金支出</span><span class="font-mono-num">${fmt(state.shift.pettyCash)} / −${fmt(state.shift.cashRefunds)} / −${fmt(cashExp)}</span></div>
          </div>
          <div>
            <div class="k63-fs-11 k63-txt-muted mb-1.5">请清点钱箱输入实点现金（支持角分小数 · 演示参考：${expectedCash}）</div>
            <input type="text" inputmode="decimal" value="${window._blindCashInput}" placeholder="输入钱箱实点现金金额" oninput="window._blindCashInput=this.value" class="w-full k63-co-in-lg font-mono-num outline-none" />
          </div>
          <button onclick="if(window._blindCashInput===''||isNaN(Number(window._blindCashInput))){showToast('请先输入实点现金金额',true);return;} v63TapGuard('shift_close', window._redrawShift, function(){ commitBlindShift(${expectedCash}); window._blindCashInput=''; })" class="w-full py-3.5 rounded-full text-xs ${armed ? 'k63-tap-armed' : 'btn-vapor'}">
            ${armed ? '再点一次确认提交盲盘（实点 ¥' + window._blindCashInput + '）' : '确认交班并推送老板验收'}
          </button>
        </div>
      </div>`);
  };
  window._redrawShift = draw;
  draw();
};

openReservedTableSheet = function (tid) {
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  const draw = () => {
    const refArm = v63IsArmed('res_ref_' + tid);
    const forfArm = v63IsArmed('res_forf_' + tid);
    renderOverlay(`
      <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
        <div onclick="v63ClearArm();closeOverlay()" class="absolute inset-0 k63-modal-backdrop"></div>
        <div class="relative sheet-up k63-sheet-box p-5 pb-7 space-y-4">
          <div class="flex items-center justify-between">
            <div>
              <div class="font-display text-lg font-semibold">${t.id} 预订锁台</div>
              <div class="text-xs k63-txt-muted mt-0.5">${t.reserveName} · ${t.guests}人 · 预计 ${t.reserveTime} 到店</div>
            </div>
            <button onclick="v63ClearArm();closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
          </div>
          <div class="p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs">
            <span class="k63-txt-muted">预收定金（开台结账自动抵消）</span>
            <span class="font-mono-num text-base k63-txt-bright">${fmt(t.deposit)}</span>
          </div>
          <button onclick="v63ClearArm();arriveReservedTable('${tid}')" class="w-full py-3.5 rounded-full btn-vapor text-sm">客人到店 · 立即开台</button>
          <div class="grid grid-cols-2 gap-2">
            <button onclick="v63TapGuard('res_ref_${tid}', window._redrawResSheet, function(){ cancelReservation('${tid}', 'refund'); })" class="py-2.5 rounded-full text-xs ${refArm ? 'k63-tap-armed' : 'btn-dark'}">${refArm ? '再点确认退定金' : '退回定金并释台'}</button>
            <button onclick="v63TapGuard('res_forf_${tid}', window._redrawResSheet, function(){ cancelReservation('${tid}', 'forfeit'); })" class="py-2.5 rounded-full text-xs ${forfArm ? 'k63-tap-armed' : 'k63-danger-soft'}">${forfArm ? '再点确认没收 ' + fmt(t.deposit) : '爽约没收定金'}</button>
          </div>
        </div>
      </div>`);
  };
  window._redrawResSheet = draw;
  draw();
};

const _origOpenPendingCash = openPendingCashSheet;
openPendingCashSheet = function () {
  const list = state.tables.filter(t => t.cashCall && ['precheck', 'occupied'].includes(t.status) && tableUnpaidSpend(t) > 0);
  const isCashier = state.role === 'boss';
  const draw = () => renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="v63ClearArm();closeOverlay()" class="absolute inset-0 k63-modal-backdrop"></div>
      <div class="relative sheet-up k63-sheet-box p-5 pb-7 space-y-3.5">
        <div class="flex items-center justify-between">
          <div>
            <div class="text-sm font-semibold k63-txt-bright">吧台待收现金 · ${list.length} 桌</div>
            <div class="k63-fs-11 k63-txt-muted mt-0.5">${isCashier ? '核对实欠金额无误后两步确认入箱，防中途加酒漏收' : '外场服务员无现金入箱权限，请交由吧台收银确认'}</div>
          </div>
          <button onclick="v63ClearArm();closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        ${list.length === 0 ? '<div class="py-8 text-center text-xs k63-txt-dim">当前无待收现金桌台</div>' : list.map(t => {
          const amt = tableUnpaidSpend(t);
          const arm = v63IsArmed('cash_in_' + t.id);
          return `
            <div class="p-3.5 rounded-2xl card-crimson space-y-3">
              <div class="flex items-center justify-between">
                <div>
                  <div class="text-sm font-semibold k63-txt-bright">${t.id} 桌 · ${t.staff || '值班'}呼叫现金买单</div>
                  <div class="k63-fs-10 k63-txt-muted mt-0.5 font-mono-num">${t.guests}人 · 开台 ${t.openedAt}</div>
                </div>
                <div class="font-mono-num text-lg font-medium k63-txt-danger">${fmt(amt)}</div>
              </div>
              ${isCashier ? `
                <div class="grid grid-cols-3 gap-2">
                  <button onclick="v63ClearArm();openTableDetail('${t.id}')" class="py-2.5 rounded-full btn-dark k63-fs-11">看账单</button>
                  <button onclick="v63TapGuard('cash_in_${t.id}', window._redrawCashIn, function(){ confirmCashDrawerIn('${t.id}'); })" class="col-span-2 py-2.5 rounded-full k63-fs-11 ${arm ? 'k63-tap-armed' : 'btn-vapor'}">${arm ? '再点确认已收钞 ' + fmt(amt) : '收到钞票 · 确认现金入箱'}</button>
                </div>` : `<div class="py-2 px-3 rounded-xl btn-dark k63-fs-11 k63-txt-muted text-center">等待吧台收银员 / 老板确认收现入箱…</div>`}
            </div>`;
        }).join('')}
      </div>
    </div>`);
  window._redrawCashIn = openPendingCashSheet;
  draw();
};

openTableActionsMenu = function () {
  const t = state.tables.find(x => x.id === state.activeTableId);
  if (!t) return;
  const draw = () => {
    const arm = v63IsArmed('cancel_tbl_' + t.id);
    renderOverlay(`
      <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
        <div onclick="v63ClearArm();openTableDetail('${t.id}')" class="absolute inset-0 k63-modal-backdrop"></div>
        <div class="relative sheet-up k63-sheet-box p-5 pb-7 space-y-3">
          <div class="flex items-center justify-between mb-1">
            <span class="text-sm font-semibold">${t.id} 台面调度</span>
            <button onclick="v63ClearArm();openTableDetail('${t.id}')" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
          </div>
          <div class="grid grid-cols-2 gap-2 text-xs">
            <button onclick="openTargetTablePicker('transfer')" class="py-3 rounded-xl btn-dark">转台（选空台）</button>
            <button onclick="openTargetTablePicker('merge')" class="py-3 rounded-xl btn-dark">并台（保留高消低消）</button>
            <button onclick="${t.linkedTo ? 'unlinkActiveTable()' : `openTargetTablePicker('link')`}" class="py-3 rounded-xl btn-dark">${t.linkedTo ? '解除联台 (' + t.linkedTo + ')' : '联台（选在座桌）'}</button>
            <button onclick="addSubBill()" class="py-3 rounded-xl btn-dark">新增搭台子单</button>
            ${t.subBills.length > 1 ? `<button onclick="mergeSubBills()" class="py-3 rounded-xl btn-dark">合并搭台子单</button>` : ''}
            <button onclick="markPrecheck()" class="py-3 rounded-xl btn-dark">打预结单（待买单）</button>
            <button onclick="v63TapGuard('cancel_tbl_${t.id}', window._redrawTblAct, function(){ cancelActiveTable(); })" class="py-3 rounded-xl ${arm ? 'k63-tap-armed' : 'k63-danger-soft'}">${arm ? '再点一次确认撤台' : '撤台'}</button>
          </div>
        </div>
      </div>`);
  };
  window._redrawTblAct = draw;
  draw();
};

openCreditTabsModal = function () {
  window._repayCh = window._repayCh || 'wx';
  const ways = [{ v: 'wx', l: '微信' }, { v: 'ali', l: '支付宝' }, { v: 'cash', l: '现金' }];
  const draw = () => renderOverlay(`
    <div class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
      <div onclick="v63ClearArm();closeOverlay()" class="absolute inset-0 k63-modal-backdrop"></div>
      <div class="relative sheet-up k63-sheet-box p-5 pb-7 space-y-3">
        <div class="flex items-center justify-between">
          <span class="text-sm font-semibold">签单未回款账本</span>
          <button onclick="v63ClearArm();closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs">✕</button>
        </div>
        ${state.creditTabs.some(c => !c.settled) ? `
          <div class="flex items-center justify-between">
            <span class="k63-fs-11 k63-txt-muted">本次回款入账渠道</span>
            <div class="flex gap-1.5">
              ${ways.map(m => `<button onclick="window._repayCh='${m.v}';window._redrawCred()" class="k63-co-pill ${window._repayCh===m.v ? 'btn-silver' : 'btn-dark'}">${m.l}</button>`).join('')}
            </div>
          </div>` : ''}
        ${state.creditTabs.map(c => {
          const arm = v63IsArmed('cred_' + c.id);
          return `
            <div class="p-3.5 rounded-2xl card-metal flex items-center justify-between gap-2 text-xs">
              <div>
                <div class="font-medium k63-txt-bright">${c.signer} · ${c.table}</div>
                <div class="k63-fs-10 k63-txt-muted mt-0.5">${c.time} · ${c.note}</div>
              </div>
              ${c.settled
                ? '<span class="k63-fs-11 k63-txt-muted">已回款</span>'
                : `<button onclick="v63TapGuard('cred_${c.id}', window._redrawCred, function(){ settleCreditTab('${c.id}'); })" class="px-3 py-1.5 rounded-full k63-fs-11 shrink-0 ${arm ? 'k63-tap-armed' : 'btn-silver'}">${arm ? '再点确认回款 ' + fmt(c.amt) : '核销 ' + fmt(c.amt)}</button>`}
            </div>`;
        }).join('')}
      </div>
    </div>`);
  window._redrawCred = draw;
  draw();
};

// 手机管店补齐删除酒品与改桌号/删桌（两步防误触，解决输错名字变死胡同）
const _origOpenEditDrink = openEditDrinkModal;
openEditDrinkModal = function (id) {
  _origOpenEditDrink(id);
  if (!id) return;
  const m = state.shopMenu.find(x => x.id === id);
  if (!m) return;
  const sheet = document.querySelector('#overlay-root .sheet-up');
  if (sheet && !document.getElementById('sm-dr-del')) {
    const btn = document.createElement('button');
    btn.id = 'sm-dr-del';
    btn.className = 'w-full py-2.5 rounded-full k63-danger-soft text-xs';
    btn.textContent = '删除此酒品';
    btn.onclick = function () {
      if (btn.dataset.arm !== '1') {
        btn.dataset.arm = '1';
        btn.className = 'w-full py-2.5 rounded-full k63-tap-armed text-xs';
        btn.textContent = '再点一次确认删除《' + m.name + '》';
        return;
      }
      state.shopMenu = state.shopMenu.filter(x => x.id !== id);
      closeOverlay(); renderApp();
      showToast('已删除酒品《' + m.name + '》');
    };
    sheet.appendChild(btn);
  }
};

const _origOpenEditTableMin = openEditTableMinModal;
openEditTableMinModal = function (tid) {
  _origOpenEditTableMin(tid);
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  const sheet = document.querySelector('#overlay-root .sheet-up');
  if (sheet && !document.getElementById('sm-tb-del')) {
    const btn = document.createElement('button');
    btn.id = 'sm-tb-del';
    btn.className = 'w-full py-2.5 rounded-full k63-danger-soft text-xs';
    btn.textContent = '停用并删除 ' + t.id + ' 桌台';
    btn.onclick = function () {
      if (t.status !== 'empty') { showToast('当前桌台在座或有预订，结清后才可停用', true); return; }
      if (btn.dataset.arm !== '1') {
        btn.dataset.arm = '1';
        btn.className = 'w-full py-2.5 rounded-full k63-tap-armed text-xs';
        btn.textContent = '再点一次确认停用删除 ' + t.id;
        return;
      }
      state.tables = state.tables.filter(x => x.id !== tid);
      closeOverlay(); renderApp();
      showToast('已停用删除桌台 ' + tid);
    };
    sheet.appendChild(btn);
  }
};

// 一键评审跳转器（供工作台顶部 0.6.11 快捷胶囊和 URL 参数直达）
function jumpV611Demo(scene) {
  initV611State();
  closeOverlay();
  v63ClearArm();
  if (scene === 'checkout') {
    state.role = 'boss'; updateStudioRoleBtns();
    state.tab = 'tables'; state.activeTableId = 'A1'; state.activeSubBillIdx = 0;
    startCheckout();
    state.checkout.showDealTray = true;
    renderApp();
  } else if (scene === 'voucher') {
    jumpV611Demo('checkout');
    openGrouponVoucherModal();
  } else if (scene === 'pkg') {
    state.role = 'boss'; updateStudioRoleBtns();
    state.tab = 'tables'; state.activeTableId = 'A1'; state.activeSubBillIdx = 0;
    state.orderMenuCat = '团购'; state.subScreen = 'ordering';
    renderApp();
    openGroupPkgChoiceModal('pkg_duo611');
  } else if (scene === 'draft') {
    state.role = 'boss'; updateStudioRoleBtns();
    state.tab = 'tables'; state.activeTableId = 'A1'; state.activeSubBillIdx = 0;
    state.orderMenuCat = '特调'; state.subScreen = 'ordering';
    if (!state.orderDraft.length) {
      const m1 = state.menu.find(x => x.cat === '特调') || state.menu[0];
      state.orderDraft = [
        { uid: uid(), menuId: m1.id, name: m1.name, spec: '少冰 · 标准', qty: 2, price: m1.price, state: 'served', gifted: false, paidOnline: false },
        { uid: uid(), menuId: 'pkg_duo611', name: '双人微醺任选套餐', spec: '烟熏尼格罗尼 + 紫苏金汤力 + 黑松露薯条', qty: 1, price: 168, state: 'held', gifted: false, paidOnline: false, isGroupPkg: true }
      ];
    }
    renderApp();
    openOrderDraftSheet();
  } else if (scene === 'member_boss') {
    state.role = 'boss'; updateStudioRoleBtns();
    state.tab = 'dashboard'; state.subScreen = null;
    renderApp();
    openMemberSheet('manage', 0, 'A1');
    window._mbTry8842();
    window._mbPick('m1');
    window._mbToggleRefundBox();
  } else if (scene === 'member_pay_staff') {
    state.role = 'staff'; updateStudioRoleBtns();
    state.tab = 'tables'; state.activeTableId = 'A1';
    startCheckout();
    openMemberSheet('pay', 420, 'A1');
    window._mbTry8842();
    window._mbPick('m1');
  } else if (scene === 'twotap') {
    state.role = 'boss'; updateStudioRoleBtns();
    state.tab = 'orders'; state.subScreen = null;
    renderApp();
    if (state.orders[0]) {
      openOrderDetailModal(state.orders[0].id);
      v63TapGuard('rev_' + state.orders[0].id, window._redrawOd, function(){});
    }
  }
}

const DEVICE_PRESETS = {
  se:  { w: 375, h: 667, r: 28, cls: ['dev-narrow', 'dev-compact'], label: 'iPhone SE · 375×667（矮屏苹果）' },
  pro: { w: 393, h: 852, r: 46, cls: [],                             label: 'iPhone 15 Pro · 393×852（标准灵动岛）' },
  max: { w: 430, h: 932, r: 50, cls: ['dev-tall'],                   label: 'iPhone 16 Pro Max · 430×932（超大屏）' },
  s25: { w: 360, h: 800, r: 36, cls: ['dev-narrow'],                 label: '三星 S25 · 360×800（窄长安卓屏）' },
};
function switchDevicePreset(key) {
  const d = DEVICE_PRESETS[key] || DEVICE_PRESETS.pro;
  const pf = document.querySelector('.phone-frame');
  if (pf) {
    pf.style.setProperty('--dev-w', d.w + 'px');
    pf.style.setProperty('--dev-h', d.h + 'px');
    pf.style.setProperty('--dev-radius', d.r + 'px');
    pf.classList.remove('dev-narrow', 'dev-compact', 'dev-tall');
    d.cls.forEach(c => pf.classList.add(c));
  }
  document.querySelectorAll('.dev-btn').forEach(b => {
    const on = b.getAttribute('data-dev') === key;
    b.className = 'dev-btn px-2 py-1 rounded-full text-[10.5px] font-mono-num ' + (on ? 'bg-[#E5E8F0] text-[#060609] font-medium' : 'text-[#8E93A4] hover:text-[#F3F4F8]');
  });
  const hint = document.getElementById('hint-text');
  if (hint) hint.textContent = '当前预览机型：' + d.label + ' · 顶胶囊/底安全区/窄屏防挤爆实时联动';
  setTimeout(() => { if (state.tab === 'dashboard' && typeof initV63PulseCanvas === 'function') initV63PulseCanvas(); }, 250);
}

window.onload = function () {
  const p = new URLSearchParams(location.search);
  const t = p.get('tab');
  const r = p.get('role');
  const dev = p.get('dev');
  const screen = p.get('screen');
  const sub = p.get('sub');
  if (t === 'guest') { state.role = 'guest'; }
  else if (t === 'recruit' || t === 'ai') { state.role = r === 'staff' ? 'staff' : 'boss'; state.tab = state.role === 'staff' ? 'tables' : 'dashboard'; state.subScreen = 'recruit'; }
  else if (t && ['dashboard','tables','orders','more'].includes(t)) { state.role = r === 'staff' ? 'staff' : 'boss'; state.tab = t; }
  if (p.get('cold') === '1') ensureRecruitState().coldNight = true;
  const rcTab = p.get('rcTab');
  if (rcTab && ['todo','sent','pending'].includes(rcTab)) ensureRecruitState().subTab = rcTab;
  if (sub && ['shop_staff','shop_menu','shop_tables','shop_rules','reservations'].includes(sub)) {
    state.role = 'boss'; state.tab = 'more'; state.subScreen = sub;
  }
  const logo = p.get('logo');
  const motion = p.get('motion');
  if (logo && ['A','B','C'].includes(logo.toUpperCase())) state.loginUi.logo = logo.toUpperCase();
  if (motion && ['v1','v2'].includes(motion.toLowerCase())) state.loginUi.motion = motion.toLowerCase();
  updateStudioRoleBtns();
  if (screen === 'login' || screen === 'login_wx') {
    openLoginPreview(screen === 'login_wx' ? 'wx' : 'pwd');
  } else {
    renderApp();
  }
  if (dev && DEVICE_PRESETS[dev]) switchDevicePreset(dev);
  const modal = p.get('modal');
  if (modal === 'wake') openLockerExpiringModal();
  else if (modal === 'wake_expired') { state.lockerWakeTab = 'expired'; openLockerExpiringModal(); }
  else if (modal === 'wake_detail') openLockerExpiringModal('5910');
  else if (modal === 'cash') openPendingCashSheet();
  else if (modal === 'staff_qr') openStaffQrPaySheet('A1');
  else if (modal === 'team') openV63TeamModal();
  else if (modal === 'team_detail') { v63RankUi.expandedStaff = '阿杰'; openV63TeamModal(true); }
  else if (modal === 'invite_card' || screen === 'guest_invite') openGuestInviteScreen(p.get('guest') || 'rc1', p.get('pub') === '1');
  else if (modal === 'wx_share') { state.subScreen = 'recruit'; renderApp(); openRecruitWeChatShareModal(p.get('guest') || 'rc1'); }
  else if (modal === 'v611_checkout') jumpV611Demo('checkout');
  else if (modal === 'v611_voucher') jumpV611Demo('voucher');
  else if (modal === 'v611_pkg') jumpV611Demo('pkg');
  else if (modal === 'v611_draft') jumpV611Demo('draft');
  else if (modal === 'v611_member_boss') jumpV611Demo('member_boss');
  else if (modal === 'v611_member_staff') jumpV611Demo('member_pay_staff');
  else if (modal === 'v611_twotap') jumpV611Demo('twotap');
};"""
)

html = html.replace("__POSTER_BG_URI__", POSTER_BG_URI)
open(OUT_HTML, "w", encoding="utf-8").write(html)
print(f"SUCCESS: wrote {OUT_HTML} ({len(html):,} chars)")
