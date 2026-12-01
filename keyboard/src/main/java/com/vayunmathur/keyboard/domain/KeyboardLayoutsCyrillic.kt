package com.vayunmathur.keyboard.domain

/** Cyrillic-family layouts, after Latin. One layout per line of [CYRILLIC_LAYOUT_DATA]. */
internal val cyrillicKeyboardLayouts: List<KeyboardLayout> by lazy { parseLayouts(CYRILLIC_LAYOUT_DATA) }

private const val CYRILLIC_LAYOUT_DATA = """
ru|Русский|Russian · ЙЦУКЕН|йцукенгшщзхъ~фывапролджэ~ячсмитьбю||е=ё~ь=ъ~и=й|P
uk|Українська|Ukrainian · ЙЦУКЕН|йцукенгшщзхї~фівапролджє~ячсмитьбю||г=ґ~і=ї~е=є~ь='|P
be|Беларуская|Belarusian · ЙЦУКЕН|йцукенгшўзх'~фывапролджэ~ячсмітьбю||е=ё~у=ў~і='|P
bg|Български|Bulgarian · phonetic|явертъуиопч~асдфгхйклшщ~зьцжбнмю
sr|Српски|Serbian (Cyrillic) · ЈЦУКЕН|љњертзуиопшђ~асдфгхјклчћж~џцвбнм
mk|Македонски|Macedonian · ЈЦУКЕН|љњертѕуиопшѓ~асдфгхјклчќж~зџцвбнм
kk|Қазақша|Kazakh · ЙЦУКЕН|әіңғүұқөһ~йцукенгшщзхъ~фывапролджэ~ячсмитьбю||е=ё~и=й|P
tg|Тоҷикӣ|Tajik · ЙЦУКЕН|ғқӣӯҳҷ~йцукенгшщзхъ~фывапролджэ~ячсмитьбю||е=ё|P
ky|Кыргызча|Kyrgyz · ЙЦУКЕН|ңөү~йцукенгшщзхъ~фывапролджэ~ячсмитьбю||е=ё|P
tt|Татарча|Tatar · ЙЦУКЕН|әөүҗңһ~йцукенгшщзхъ~фывапролджэ~ячсмитьбю||е=ё|P
ba|Башҡортса|Bashkir · ЙЦУКЕН|әөүғҙҫңһҡ~йцукенгшщзхъ~фывапролджэ~ячсмитьбю||е=ё|P
mn|Монгол|Mongolian · ЙЦУКЕН|өү~йцукенгшщзхъ~фывапролджэ~ячсмитьбю||е=ё|P
cv|Чӑвашла|Chuvash · ЙЦУКЕН|ӑӗҫӳ~йцукенгшщзхъ~фывапролджэ~ячсмитьбю||е=ё|P
"""
