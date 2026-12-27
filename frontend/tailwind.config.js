/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  darkMode: 'class',
  theme: {
    extend: {
      colors: {
        canvas: 'rgb(var(--kb-canvas) / <alpha-value>)',
        'on-surface': 'rgb(var(--kb-on-surface) / <alpha-value>)',
        'on-surface-variant': 'rgb(var(--kb-on-surface-variant) / <alpha-value>)',
        primary: 'rgb(var(--kb-primary) / <alpha-value>)',
        'on-primary': 'rgb(var(--kb-on-primary) / <alpha-value>)',
        'on-primary-container': 'rgb(var(--kb-on-primary-container) / <alpha-value>)',
        'four-cyan': 'rgb(var(--kb-four-cyan) / <alpha-value>)',
        'four-cyan-light': 'rgb(var(--kb-four-cyan-light) / <alpha-value>)',
        'six-violet': 'rgb(var(--kb-six-violet) / <alpha-value>)',
        'six-violet-light': 'rgb(var(--kb-six-violet-light) / <alpha-value>)',
        'wicket-crimson': 'rgb(var(--kb-wicket-crimson) / <alpha-value>)',
        'wicket-crimson-light': 'rgb(var(--kb-wicket-crimson-light) / <alpha-value>)',
        'extra-amber': 'rgb(var(--kb-extra-amber) / <alpha-value>)',
        'extra-amber-light': 'rgb(var(--kb-extra-amber-light) / <alpha-value>)',
      },
      fontFamily: {
        display: ['"Barlow Condensed"', 'sans-serif'],
        score: ['"Barlow Condensed"', 'sans-serif'],
        sans: ['"Inter"', 'sans-serif'],
      },
      fontSize: {
        'score-hero': ['46px', { lineHeight: '46px', letterSpacing: '-0.5px', fontWeight: '700' }],
        'display-md': ['22px', { lineHeight: '26px', letterSpacing: '0.4px', fontWeight: '700' }],
        'title-md': ['15px', { lineHeight: '20px', fontWeight: '600' }],
        'body-md': ['14px', { lineHeight: '20px', fontWeight: '400' }],
        'body-sm': ['13px', { lineHeight: '18px', fontWeight: '400' }],
        'label-lg': ['13px', { lineHeight: '18px', letterSpacing: '0.1px', fontWeight: '600' }],
        'label-sm': ['12px', { lineHeight: '16px', letterSpacing: '0.3px', fontWeight: '600' }],
      },
      keyframes: {
        shimmer: {
          '0%': { backgroundPosition: '-200% 0' },
          '100%': { backgroundPosition: '200% 0' },
        },
        'ball-in': {
          '0%': { opacity: '0', transform: 'translateY(-8px) scale(0.985)' },
          '100%': { opacity: '1', transform: 'translateY(0) scale(1)' },
        },
      },
      animation: {
        shimmer: 'shimmer 1.8s linear infinite',
        'ball-in': 'ball-in 240ms cubic-bezier(0.2, 0, 0, 1)',
      },
    },
  },
  plugins: [],
};
