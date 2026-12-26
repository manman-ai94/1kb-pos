import type { Config } from 'tailwindcss'

export default {
  content: ['./index.html', './src/**/*.{vue,ts,tsx}'],
  darkMode: 'class',
  corePlugins: {
    preflight: false
  },
  theme: {
    extend: {
      colors: {
        obsidian: {
          void: '#060609',
          surface: '#0F0F14',
          elevated: '#17171F',
          border: 'rgba(207, 214, 230, 0.11)'
        },
        platinum: {
          DEFAULT: '#CFD6E6',
          bright: '#E5E8F0',
          muted: '#8890A4'
        },
        crimson: {
          DEFAULT: '#C4253D',
          hover: '#D9344D',
          soft: 'rgba(196, 37, 61, 0.14)'
        }
      },
      fontFamily: {
        num: ['Outfit', '-apple-system', 'BlinkMacSystemFont', 'sans-serif'],
        sans: [
          '-apple-system',
          'BlinkMacSystemFont',
          '"PingFang SC"',
          '"Hiragino Sans GB"',
          '"Microsoft YaHei"',
          'sans-serif'
        ]
      }
    }
  },
  plugins: []
} satisfies Config
