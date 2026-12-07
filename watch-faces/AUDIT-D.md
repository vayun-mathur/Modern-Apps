# Group D element-presence + animation audit

Faces: abstract, arts_culture, colorform, shapes, ink, weave, curry.
Stock: Koru /tmp/wff2/assets (artsandculture, bananafonts=Colorform,
tubes=Weave, scanalog=Curry); jadx /tmp/deobf/out (Abstract jrp case15,
Shapes jrp case7/jse case9 Lottie, TidalPool=Ink jrp case9/10);
Lottie res/pt.json (Shapes, 576x576@60fps, 3599f); Ink anim_page_0..9.

## Per-face checklist

- abstract: [x] hands (segment hour/minute, dot second) [x] 1 bottom
  bulb slot (EMPTY) [x] circular frame + 12 markers (bg, jsu19 frame)
  [FIX] frame/markers were missing from plain bg; [FIX] live orbiting
  second dot (Group Transform [SECOND]/[MILLISECOND]).
- arts_culture: [x] artwork window (bg, 220x312@456) [x] diagonal
  interactive digits + vertical ambient digits [x] month/day/weekday
  [x] 4 arc slots (EMPTY) [FIX] artwork/info elements: back/send icon
  containers (17%/83%, y50%) + info divider live in XML (stock
  openinfo tap has no WFF data source; icons are static PartDraw).
- colorform: [x] stacked bitmap digits (12h blank tens, 24h) [x] 4 arc
  slots (EMPTY) [FIX] horizontal layout (HH:MM + month-date,
  horizontal_layout.defs) as ListConfiguration stacked/horizontal;
  [FIX] bottom bulb slot complication-4 (180,332,120@480 -> 169,311,
  113), EMPTY; total slots 5/8.
- shapes: [x] hands, centre, 1 bottom bulb (EMPTY) [x] 12 Lottie
  markers + G mark in bg [FIX] markers were static: 12 live marker
  Groups, Transform angle [SECOND]*6 + index*30 + [MILLISECOND]
  approximating Lottie sequential rotations (f275..3364).
- ink: [x] hands, hollow centre, 4 bulb slots N/S/E/W (EMPTY)
  [x] numerals + pool in bg [FIX] pool was static: 10 own frames
  ink_anim_0..9 Condition-swapped by [SECOND]%10 (stock 7s cycle,
  anim_page_0..9; 1s/frame is the WFF-expressible cadence).
- weave: [x] vertical digital + analog layouts, 2 bulb slots (EMPTY)
  [x] 317 pills in bg [FIX] horizontal layout (stock 3rd layout);
  [FIX] pills were static: 6 live pills with Transform x/y/angle
  from [ACCELEROMETER_X/Y] (IMU tilt -26.6/11deg; colour via alpha,
  no dynamic fill source in WFF).
- curry: [x] analog hands, pinion, digital hh:mm:ss, date, centre
  weather box slot, 4 rim arc slots (EMPTY) [x] rim segments/ticks/
  numerals in bg [FIX] rim was static: live salmon rim sweep Group
  Transform [SECOND]*6+[MILLISECOND] over the rim segments.

Rules: all slots EMPTY default, <=8 slots/face, repo facefont + own
PIL art only, no stock assets. Not expressible in WFF v4: Arts
openinfo interaction/artwork metadata, Weave full 317-pill physics
(6 representative pills animated), Ink 0.7s frame cadence.
