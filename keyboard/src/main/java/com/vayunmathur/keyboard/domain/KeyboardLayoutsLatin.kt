package com.vayunmathur.keyboard.domain

/** Latin-family layouts, in picker order. One layout per line of [LATIN_LAYOUT_DATA]. */
internal val latinKeyboardLayouts: List<KeyboardLayout> by lazy { parseLayouts(LATIN_LAYOUT_DATA) }

private const val LATIN_LAYOUT_DATA = """
en_qwerty|English|English · QWERTY|*|||L|E
en_dvorak|English (Dvorak)|English · Dvorak|',.pyfgcrl~aoeuidhtns~;qjkxbmwvz|||L|E
en_colemak|English (Colemak)|English · Colemak|qwfpgjluy;~arstdhneio~zxcvbkm,./|||L|E
en_workman|English (Workman)|English · Workman|qdrwbjfup;~ashtgyneoi~zxmcvkl,./|||L|E
de_qwertz|Deutsch|German · QWERTZ|qwertzuiopü~asdfghjklöä~yxcvbnm||s=ß~e=éèêë~a=äàáâã~o=öòóôø~u=üùúû|L
fr_azerty|Français|French · AZERTY|azertyuiop~qsdfghjklm~wxcvbn||e=éèêë~a=àâáäã~u=ùûúü~i=îïíì~o=ôœòóö~c=çć~y=ÿ|L
es_qwerty|Español|Spanish · QWERTY|qwertyuiop~asdfghjklñ~zxcvbnm||a=áàâä~e=éèêë~i=íìîï~o=óòôö~u=úüùû|L
pt_qwerty|Português|Portuguese · QWERTY|qwertyuiop~asdfghjklç~zxcvbnm||a=ãáàâä~e=éêèë~i=íìîï~o=óõôòö~u=úùûü|L
it_qwerty|Italiano|Italian · QWERTY|*||a=àáâä~e=èéêë~i=ìíîï~o=òóôö~u=ùúûü|L
sv_qwerty|Svenska|Swedish / Finnish · QWERTY|qwertyuiopå~asdfghjklöä~zxcvbnm||a=åäàá~o=öø~e=é~s=š~z=ž|L
da_qwerty|Dansk / Norsk|Danish / Norwegian · QWERTY|qwertyuiopå~asdfghjklæø~zxcvbnm||a=æåàá~o=øöô~e=éë|L
pl_qwerty|Polski|Polish · QWERTY|*||a=ąàáâä~c=ćç~e=ęéèê~l=ł~n=ńñ~o=óòôö~s=ś~z=żź|L
cs_qwertz|Čeština|Czech · QWERTZ|qwertzuiop~asdfghjkl~yxcvbnm||a=á~c=č~d=ď~e=éě~i=í~n=ň~o=ó~r=ř~s=š~t=ť~u=úů~y=ý~z=ž|L
sk_qwertz|Slovenčina|Slovak · QWERTZ|qwertzuiop~asdfghjkl~yxcvbnm||a=áä~c=č~d=ď~e=é~i=í~l=ľĺ~n=ň~o=óô~r=ŕ~s=š~t=ť~u=ú~y=ý~z=ž|L
hu_qwertz|Magyar|Hungarian · QWERTZ|qwertzuiop~asdfghjkl~yxcvbnm||a=á~e=é~i=í~o=óöő~u=úüű|L
ro_qwerty|Română|Romanian · QWERTY|*||a=ăâà~i=î~s=ș~t=ț|L
hr_qwertz|Hrvatski / Srpski|Croatian / Serbian (Latin) · QWERTZ|qwertzuiopšđ~asdfghjklčćž~yxcvbnm||c=čć~s=š~z=ž~d=đ|L
tr_q|Türkçe (Q)|Turkish · Q-klavye|qwertyuıopğü~asdfghjklşi~zxcvbnmöç|QWERTYUIOPĞÜ~ASDFGHJKLŞİ~ZXCVBNMÖÇ|a=â~i=î~u=û~o=ö~g=ğ|L
tr_f|Türkçe (F)|Turkish · F-klavye|fgğıodrnhpqw~uieaütkmlyşx~jövcçzsb|FGĞIODRNHPQW~UİEAÜTKMLYŞX~JÖVCÇZSB|a=â~i=î~u=û|L
az_qwerty|Azərbaycan|Azerbaijani · QWERTY|qüertyuiopöğ~asdfghjklıə~zxcvbnmçş|QÜERTYUİOPÖĞ~ASDFGHJKLIƏ~ZXCVBNMÇŞ|a=â~i=ı~u=ü~o=ö~e=ə|F
et_qwerty|Eesti|Estonian · QWERTY|qwertyuiopüõ~asdfghjklöä~zxcvbnm||s=š~z=ž~o=õö~a=ä|L
lt_qwerty|Lietuvių|Lithuanian · QWERTY|*||a=ą~c=č~e=ęė~i=įy~s=š~u=ųū~z=ž|L
lv_qwerty|Latviešu|Latvian · QWERTY|*||a=ā~c=č~e=ē~g=ģ~i=ī~k=ķ~l=ļ~n=ņ~s=š~u=ū~z=ž|L
is_qwerty|Íslenska|Icelandic · QWERTY|*||a=áæ~d=ð~e=é~i=í~o=óö~t=þ~u=ú~y=ý|L
ca_qwerty|Català|Catalan · QWERTY|qwertyuiop~asdfghjklç~zxcvbnm||a=àá~e=èé~i=íï~o=òó~u=úü~c=ç|L
sq_qwerty|Shqip|Albanian · QWERTY|*||e=ë~c=ç|L
mt_qwerty|Malti|Maltese · QWERTY|*||c=ċ~g=ġ~h=ħ~z=ż~a=à|L
cy_qwerty|Cymraeg|Welsh · QWERTY|*||a=âáàä~e=êéèë~i=îíìï~o=ôóòö~u=ûúùü~w=ŵẃẁẅ~y=ŷýỳÿ|L
ga_qwerty|Gaeilge|Irish · QWERTY|*||a=á~e=é~i=í~o=ó~u=ú|L
eo_qwerty|Esperanto|Esperanto · QWERTY|*||c=ĉ~g=ĝ~h=ĥ~j=ĵ~s=ŝ~u=ŭ|L
id_qwerty|Indonesia / Melayu|Indonesian / Malay · QWERTY|*|||L
fil_qwerty|Filipino|Filipino · QWERTY|*||n=ñ~a=áàä~e=éè~o=óò|L
sw_qwerty|Kiswahili|Swahili · QWERTY|*|||L
af_qwerty|Afrikaans|Afrikaans · QWERTY|*||e=êëé~o=ôö~i=îï~u=ûü~a=áà|L
ha_qwerty|Hausa|Hausa · QWERTY|*||b=ɓ~d=ɗ~k=ƙ~y=ƴ|L
yo_qwerty|Yorùbá|Yoruba · QWERTY|*||a=àá~e=ẹèé~i=ìí~o=ọòó~u=ùú~s=ṣ~n=ń|L
ig_qwerty|Igbo|Igbo · QWERTY|*||i=ị~o=ọ~u=ụ~n=ṅ~a=á|L
vi_qwerty|Tiếng Việt|Vietnamese · QWERTY|*||a=ăâáàảãạ~d=đ~e=êéèẻẽẹ~i=íìỉĩị~o=ôơóòỏõọ~u=ưúùủũụ~y=ýỳỷỹỵ|L
# More Latin languages: plain QWERTY plus the letters that language adds.
sl_qwertz|Slovenščina|Slovenian · QWERTZ|qwertzuiop~asdfghjkl~yxcvbnm||c=č~s=š~z=ž|L
eu_qwerty|Euskara|Basque · QWERTY|qwertyuiop~asdfghjklñ~zxcvbnm||u=ü~a=á~e=é~i=í~o=ó|L
gl_qwerty|Galego|Galician · QWERTY|qwertyuiop~asdfghjklñ~zxcvbnm||a=á~e=é~i=í~o=ó~u=úü|L
lb_qwertz|Lëtzebuergesch|Luxembourgish · QWERTZ|qwertzuiopü~asdfghjklöä~yxcvbnm||e=ëé~a=äà~o=ö~u=ü|L
gd_qwerty|Gàidhlig|Scottish Gaelic · QWERTY|*||a=à~e=è~i=ì~o=ò~u=ù|L
br_qwerty|Brezhoneg|Breton · QWERTY|*||n=ñ~e=êé~u=ùü~a=â|L
so_qwerty|Soomaali|Somali · QWERTY|*|||L
zu_qwerty|isiZulu / isiXhosa|Zulu / Xhosa · QWERTY|*|||L
uz_qwerty|Oʻzbekcha|Uzbek · QWERTY|*||o=ʻ~g=ʻ~c=ç~s=ş|L
tk_qwerty|Türkmençe|Turkmen · QWERTY|*||a=ä~z=ž~n=ň~o=ö~s=ş~u=ü~y=ý~c=ç|L
ku_qwerty|Kurdî|Kurdish (Kurmanji) · QWERTY|*||c=ç~e=ê~i=î~s=ş~u=û|L
"""
