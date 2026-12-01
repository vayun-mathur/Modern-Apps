/// StandardEncoding names per PDF/PostScript spec (code -> glyph name)
const STANDARD_ENCODING_NAMES: [Option<&'static str>; 256] = [
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, // 0-7
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, // 8-15
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, // 16-23
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, // 24-31
    Some("space"),
    Some("exclam"),
    Some("quotedbl"),
    Some("numbersign"), // 32-35
    Some("dollar"),
    Some("percent"),
    Some("ampersand"),
    Some("quoteright"), // 36-39
    Some("parenleft"),
    Some("parenright"),
    Some("asterisk"),
    Some("plus"), // 40-43
    Some("comma"),
    Some("hyphen"),
    Some("period"),
    Some("slash"), //44-47
    Some("zero"),
    Some("one"),
    Some("two"),
    Some("three"), //48-51
    Some("four"),
    Some("five"),
    Some("six"),
    Some("seven"), //52-55
    Some("eight"),
    Some("nine"),
    Some("colon"),
    Some("semicolon"), //56-59
    Some("less"),
    Some("equal"),
    Some("greater"),
    Some("question"), //60-63
    Some("at"),
    Some("A"),
    Some("B"),
    Some("C"), //64-67
    Some("D"),
    Some("E"),
    Some("F"),
    Some("G"), //68-71
    Some("H"),
    Some("I"),
    Some("J"),
    Some("K"), //72-75
    Some("L"),
    Some("M"),
    Some("N"),
    Some("O"), //76-79
    Some("P"),
    Some("Q"),
    Some("R"),
    Some("S"), //80-83
    Some("T"),
    Some("U"),
    Some("V"),
    Some("W"), //84-87
    Some("X"),
    Some("Y"),
    Some("Z"),
    Some("bracketleft"), //88-91
    Some("backslash"),
    Some("bracketright"),
    Some("asciicircum"),
    Some("underscore"), //92-95
    Some("quoteleft"),
    Some("a"),
    Some("b"),
    Some("c"), //96-99
    Some("d"),
    Some("e"),
    Some("f"),
    Some("g"), //100-103
    Some("h"),
    Some("i"),
    Some("j"),
    Some("k"), //104-107
    Some("l"),
    Some("m"),
    Some("n"),
    Some("o"), //108-111
    Some("p"),
    Some("q"),
    Some("r"),
    Some("s"), //112-115
    Some("t"),
    Some("u"),
    Some("v"),
    Some("w"), //116-119
    Some("x"),
    Some("y"),
    Some("z"),
    Some("braceleft"), //120-123
    Some("bar"),
    Some("braceright"),
    Some("asciitilde"),
    None, //124-127
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //128-135
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //136-143
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //144-151
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //152-159
    None, //160
    Some("exclamdown"),
    Some("cent"),
    Some("sterling"),
    Some("fraction"), //161-164
    Some("yen"),
    Some("florin"),
    Some("section"),
    Some("currency"), //165-168
    Some("quotesingle"),
    Some("quotedblleft"),
    Some("guillemotleft"),
    Some("guilsinglleft"), //169-172
    Some("guilsinglright"),
    Some("fi"),
    Some("fl"),
    None, //173-176
    Some("endash"),
    Some("dagger"),
    Some("daggerdbl"),
    Some("periodcentered"), //177-180
    None,
    Some("paragraph"),
    Some("bullet"),
    Some("quotesinglbase"), //181-184
    Some("quotedblbase"),
    Some("quotedblright"),
    Some("guillemotright"),
    Some("ellipsis"), //185-188
    Some("perthousand"),
    None,
    Some("questiondown"), //189-191 (189 perthousand, 190 none, 191 questiondown)
    Some("grave"),
    Some("acute"),
    Some("circumflex"),
    Some("tilde"), //192-195
    Some("macron"),
    Some("breve"),
    Some("dotaccent"),
    Some("dieresis"), //196-199
    None,
    Some("ring"),
    Some("cedilla"),
    None, //200-203
    Some("hungarumlaut"),
    Some("ogonek"),
    Some("caron"),
    Some("emdash"), //204-207
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //208-215
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //216-223
    Some("AE"),
    Some("ordfeminine"),
    None,
    None,
    None,
    None,
    Some("Lslash"),
    Some("Oslash"), //224-231
    Some("OE"),
    Some("ordmasculine"),
    Some("ae"),
    None,
    None,
    None,
    Some("lslash"),
    Some("oslash"), //232-239
    Some("oe"),
    Some("germandbls"),
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None,
    None, //240-255 (remainder .notdef)
];
