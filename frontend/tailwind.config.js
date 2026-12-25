/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  darkMode: 'class',
  theme: {
    extend: {
      colors: {
        canvas: '#050811',
        'on-surface': '#FAFAFA',
        'on-surface-variant': '#A1A1AA',
        primary: '#10B981',
        'on-primary': '#050811',
        'on-primary-container': '#6EE7B7',
        'four-cyan': '#06B6D4',
        'four-cyan-light': '#67E8F9',
        'six-violet': '#8B5CF6',
        'six-violet-light': '#C4B5FD',
        'wicket-crimson': '#F43F5E',
        'wicket-crimson-light': '#FDA4AF',
        'extra-amber': '#F59E0B',
        'extra-amber-light': '#FDE68A',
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
