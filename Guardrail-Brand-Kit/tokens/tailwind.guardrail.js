// Guardrail — Tailwind theme extension
module.exports = {
  theme: { extend: {
    colors: {
      "primary": {
            "50": "#EBF4FF",
            "100": "#D6E8FF",
            "200": "#ADD1FF",
            "300": "#75B1FF",
            "400": "#3A93FF",
            "500": "#0080FB",
            "600": "#0066D6",
            "700": "#0050AD",
            "800": "#003A80",
            "900": "#002552"
      },
      "midnight": {
            "50": "#EEF1F9",
            "100": "#D5DCEE",
            "200": "#A9B6DA",
            "300": "#7285BD",
            "400": "#3F5496",
            "500": "#1D3377",
            "600": "#0A1F5C",
            "700": "#081A4C",
            "800": "#071636",
            "900": "#050F26"
      },
      "signal": {
            "100": "#CCFDFF",
            "300": "#66F7FD",
            "500": "#00F2FC",
            "700": "#00A9BD"
      },
      "ultraviolet": {
            "100": "#E7E0FF",
            "300": "#A58DFC",
            "500": "#4915F8",
            "700": "#3410B8"
      },
      "road": {
            "500": "#003298",
            "700": "#051B45"
      },
      "slate": {
            "0": "#FFFFFF",
            "50": "#F4F8FF",
            "100": "#E8EFFB",
            "200": "#D3E5FB",
            "300": "#B7C5DE",
            "400": "#8A9BBB",
            "500": "#5E7094",
            "600": "#3F5073",
            "700": "#26355A",
            "800": "#141F3D",
            "900": "#0B1430"
      },
      "success": {
            "50": "#E6F6EC",
            "500": "#12A150",
            "700": "#0B7A3B"
      },
      "warning": {
            "50": "#FFF4DB",
            "500": "#F5A300",
            "700": "#8A5A00"
      },
      "danger": {
            "50": "#FDECEC",
            "500": "#E5484D",
            "700": "#B42328"
      }
},
    fontFamily: { display: ['Poppins','system-ui','sans-serif'], sans: ['Inter','system-ui','sans-serif'] },
    backgroundImage: { 'gr-brand': 'linear-gradient(135deg,#00F2FC 0%,#0080FB 45%,#4915F8 100%)' },
    borderRadius: { gr: '12px', 'gr-lg': '20px' }
  } }
};
