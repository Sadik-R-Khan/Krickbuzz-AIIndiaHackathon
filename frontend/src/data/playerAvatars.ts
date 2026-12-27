// Static map of all locally bundled player portraits in frontend/public/players/.
// 8 marquee portraits from Wikimedia Commons (see public/players/ATTRIBUTION.md) + 14 user-supplied local PNGs.
// Unmapped players never render an <img> tag, guaranteeing zero 404 console errors.
export const PLAYER_AVATARS: Record<string, string> = {
  // India (11/11)
  'r-sharma': '/players/r-sharma.jpg',
  'y-jaiswal': '/players/y-jaiswal.png',
  'v-kohli': '/players/v-kohli.jpg',
  's-yadav': '/players/s-yadav.png',
  'h-pandya': '/players/h-pandya.jpg',
  'r-pant': '/players/r-pant.jpg',
  'r-jadeja': '/players/r-jadeja.png',
  'a-patel': '/players/a-patel.png',
  'j-bumrah': '/players/j-bumrah.jpg',
  'a-singh': '/players/a-singh.png',
  'k-yadav': '/players/k-yadav.png',

  // Australia (11/11)
  't-head': '/players/t-head.jpg',
  'm-marsh': '/players/m-marsh.jpg',
  's-smith': '/players/s-smith.png',
  'g-maxwell': '/players/g-maxwell.png',
  'm-stoinis': '/players/m-stoinis.jpg',
  'j-inglis': '/players/j-inglis.png',
  't-david': '/players/t-david.png',
  'p-cummins': '/players/p-cummins.png',
  'm-starc': '/players/m-starc.png',
  'a-zampa': '/players/a-zampa.png',
  'j-hazlewood': '/players/j-hazlewood.png',
};
