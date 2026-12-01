package com.vayunmathur.keyboard.domain

/** Remaining scripts. One layout per line of [OTHER_LAYOUT_DATA]; see [parseLayouts]. */
internal val otherScriptKeyboardLayouts: List<KeyboardLayout> by lazy { parseLayouts(OTHER_LAYOUT_DATA) }

private const val OTHER_LAYOUT_DATA = """
el|Ελληνικά|Greek|ςερτυθιοπ~ασδφγηξκλ~ζχψωβνμ||α=ά~ε=έ~η=ή~ι=ίϊΐ~ο=ό~υ=ύϋΰ~ω=ώ~σ=ς|P
he|עברית|Hebrew|קראטוןםפ~שדגכעיחלךף~זסבהנמצתץ
ar|العربية|Arabic|ضصثقفغعهخحجد~شسيبلاتنمكط~ئءؤرىةوزظذ||ا=أإآ~ه=ة~و=ؤ~ي=ى~ء=ئؤأإ|P
fa|فارسی|Persian|ضصثقفغعهخحجچ~شسیبلاتنمکگ~ظطزرذدپوژ||ا=آأإ~ه=ة~و=ؤ~ی=ئي~ک=ك|P
hi_inscript|हिन्दी|Hindi / Marathi · InScript|ौैाीूबहगदजड़~ोे्िुपरकतचट~ॉंमनवलस,.य|औऐआईऊभङघधझढञ~ओएअइउफऱखथछठ~ऑँणऩऴळशष।य़
# InScript: one arrangement of sound positions shared by every Indic script, mapped
# into each script's Unicode block; positions that script lacks are removed rather
# than left as unassigned codepoints. Shift is the second layer: no Indic script has case.
bn_inscript|বাংলা|Bengali · InScript|ৌৈাীূবহগদজড়~োে্িুপরকতচট~ংমনলস,.য|ঔঐআঈঊভঙঘধঝঢঞ~ওএঅইউফরখথছঠ~ঁণনলশষ.য়
pa_inscript|ਪੰਜਾਬੀ|Punjabi (Gurmukhi) · InScript|ੌੈਾੀੂਬਹਗਦਜਡ਼~ੋੇ੍ਿੁਪਰਕਤਚਟ~ਂਮਨਵਲਸ,.ਯ|ਔਐਆਈਊਭਙਘਧਝਢਞ~ਓਏਅਇਉਫਰਖਥਛਠ~ਁਣਨਵਲ਼ਸ਼,.ਯ
gu_inscript|ગુજરાતી|Gujarati · InScript|ૌૈાીૂબહગદજડ઼~ોે્િુપરકતચટ~ૉંમનવલસ,.ય|ઔઐઆઈઊભઙઘધઝઢઞ~ઓએઅઇઉફરખથછઠ~ઑઁણનવળશષ.ય
or_inscript|ଓଡ଼ିଆ|Odia · InScript|ୌୈାୀୂବହଗଦଜଡ଼~ୋେ୍ିୁପରକତଚଟ~ଂମନଵଲସ,.ଯ|ଔଐଆଈଊଭଙଘଧଝଢଞ~ଓଏଅଇଉଫରଖଥଛଠ~ଁଣନଵଳଶଷ.ୟ
th|ไทย|Thai · Kedmanee|ๆไำพะัีรนยบลฃ~ฟหกดเ้่าสวง~ผปแอิืทมใฝ|๐"ฎฑธํ๊ณฯญฐ,ฅ~ฤฆฏโฌ็๋ษศซ.~()ฉฮฺ์?ฒฬฦ
# Composed scripts (see com.vayunmathur.keyboard.platform.ime.Composer).
ko_dubeolsik|한국어|Korean · 두벌식 (Dubeolsik)|ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔ~ㅁㄴㅇㄹㅎㅗㅓㅏㅣ~ㅋㅌㅊㅍㅠㅜㅡ|ㅃㅉㄸㄲㅆㅛㅕㅑㅒㅖ~ㅁㄴㅇㄹㅎㅗㅓㅏㅣ~ㅋㅌㅊㅍㅠㅜㅡ||||HANGUL
zh_pinyin|中文 (拼音)|Chinese · Pinyin, simplified|*|||||PINYIN_SIMPLIFIED|，|。
zh_pinyin_tc|中文 (拼音・繁)|Chinese · Pinyin, traditional|*|||||PINYIN_TRADITIONAL|，|。
zh_bopomofo|中文 (注音)|Chinese · Bopomofo 大千, traditional|ㄅㄉˇˋㄓˊ˙ㄚㄞㄢㄦ~ㄆㄊㄍㄐㄔㄗㄧㄛㄟㄣ~ㄇㄋㄎㄑㄕㄘㄨㄜㄠㄤ~ㄈㄌㄏㄒㄖㄙㄩㄝㄡㄥ|||||BOPOMOFO|，|。
ja_romaji|日本語 (ローマ字)|Japanese · romaji to kana; shift types katakana|*|||||ROMAJI|、|。
ja_kana|日本語 (かな)|Japanese · JIS kana|ぬふあうえおやゆよわほへ~たていすかんなにらせ゛゜~ちとしはきくまのりれけむ~つさそひこみもねるめろ|ぬふぁぅぇぉゃゅょをーへ~たてぃすかんなにらせ゛゜~ちとしはきくまのりれけむ~っさそひこみもね、。・||||KANA|、|。
ka|ქართული|Georgian|ქწერტყუიოპ~ასდფგჰჯკლ~ზხცვბნმ|ქჭეღთყუიოპ~აშდფგჰჟკლ~ძხჩვბნმ
ta_inscript|தமிழ்|Tamil · InScript|ௌைாீூஹஜ~ோே்ிுபரகதசட~ஂமநவலஸ,.ய|ஔஐஆஈஊஙஜ~ஓஏஅஇஉபறகதசட~ஂணனழளஶஷ.ய|ே=ெஎ~ோ=ொஒ~ஂ=ஃ~ந=ஞ~ௌ=ௗ|P
te_inscript|తెలుగు|Telugu · InScript|ౌైాీూబహగదజడ఼~ోే్ిుపరకతచట~ంమనవలస,.య|ఔఐఆఈఊభఙఘధఝఢఞ~ఓఏఅఇఉఫఱఖథఛఠ~ఁణనఴళశష.య|ే=ెఎ~ో=ొఒ~ం=ఃఀ~ర=ఋృౠ~ల=ఌౢ~చ=ౘ~జ=ౙ~ా=ఽ|P
kn_inscript|ಕನ್ನಡ|Kannada · InScript|ೌೈಾೀೂಬಹಗದಜಡ಼~ೋೇ್ಿುಪರಕತಚಟ~ಂಮನವಲಸ,.ಯ|ಔಐಆಈಊಭಙಘಧಝಢಞ~ಓಏಅಇಉಫಱಖಥಛಠ~ಁಣನವಳಶಷ.ಯ|ೇ=ೆಎ~ೋ=ೊಒ~ಂ=ಃ~ರ=ಋೃೠ~ಲ=ಌೞ~ಾ=ಽ|P
ml_inscript|മലയാളം|Malayalam · InScript|ൌൈാീൂബഹഗദജഡ഼~ോേ്ിുപരകതചട~ംമനവലസ,.യ|ഔഐആഈഊഭങഘധഝഢഞ~ഓഏഅഇഉഫറഖഥഛഠ~ഁണഩഴളശഷ.യ|േ=െഎ~ോ=ൊഒ~ം=ഃ~ര=ഋൃർ~ല=ഌൽൾ~ന=ൻൺ~ക=ൿ~ാ=ഽ~ൌ=ൗ|P
hy|Հայերեն|Armenian · alphabetical|աբգդեզէըթժ~իլխծկհձղճմ~յնշոչպջռսվ~տրցւփքօֆև
lo|ລາວ|Lao · alphabetical|ກຂຄງຈສຊຍດ~ຕຖທນບປຜຝພ~ຟມຢຣລວຫອຮ|ະັາຳິີຶືຸ~ູົຼຽເແໂໃໄ~່້໊໋ໍ໌ໆໜໝ
km|ភាសាខ្មែរ|Khmer · alphabetical|កខគឃងចឆជឈញដ~ឋឌឍណតថទធនបផ~ពភមយរលវឝឞសហ~ឡអឣឤឥឦឧឨឩ|ឪឫឬឭឮឯឰឱឲឳ឴~឵ាិីឹឺុូួើឿ~ៀេែៃោៅំះៈ៉៊~់៌៍៎៏័៑្៓
si|සිංහල|Sinhala · alphabetical|අආඇඈඉඊඋඌඍඎ~ඏඐඑඒඓඔඕඖකඛ~ගඝඞඟචඡජඣඤඥ~ඦටඨඩඪණඬතථ|දධනඳපඵබභමඹ~යරලවශෂසහළෆ~්ාැෑිීුූෘෙ~ේෛොෝෞෟෲෳං
my|မြန်မာ|Burmese · alphabetical|ကခဂဃငစဆဇ~ဈဉညဋဌဍဎဏ~တထဒဓနပဖဗ~ဘမယရလဝသဟ|ဠအဢဣဤဥဦဧ~ဨဩဪါာိီု~ူေဲဳဴဵံ့~း္်ျြွှ။
bo|བོད་ཡིག|Tibetan · alphabetical|ཀཁགགྷངཅཆཇ~ཉཊཋཌཌྷཎཏཐ~དདྷནཔཕབབྷམ~ཙཚཛཛྷཝཞཟའ|ཡརལཤཥསཧཨ~ཀྵཪཫཬཱཱིིུ~ཱུྲྀཷླྀཹེཻོ~ཽཾཿ྄ཱྀྀྂྃ
dv|ދިވެހި|Dhivehi (Thaana) · alphabetical|ހށނރބޅކ~އވމފދތލ~ގޏސޑޒޓޔ~ޕޖޗޘ|ޙޚޛޜޝޞޟ~ޠޡޢޣޤޥަ~ާިީުޫެޭ~ޮޯްޱ
chr|ᏣᎳᎩ|Cherokee · syllabary|ᎠᎡᎢᎣᎤᎥᎦᎧᎨᎩᎪ~ᎫᎬᎭᎮᎯᎰᎱᎲᎳᎴᎵ~ᎶᎷᎸᎹᎺᎻᎼᎽᎾᎿᏀ~ᏁᏂᏃᏄᏅᏆᏇᏈᏉᏊ|ᏋᏌᏍᏎᏏᏐᏑᏒᏓᏔᏕ~ᏖᏗᏘᏙᏚᏛᏜᏝᏞᏟᏠ~ᏡᏢᏣᏤᏥᏦᏧᏨᏩᏪᏫ~ᏬᏭᏮᏯᏰᏱᏲᏳᏴᏵ
am|አማርኛ / ትግርኛ|Amharic / Tigrinya · consonant then vowel|ሀለሐመሠረሰሸቀቐበ~ቨተቸኀነኘከኸዐዘዠ~የደዸጀገጘጠጨጰጸፀ~ፈፐአኡኢኣኤእኦ|||||ETHIOPIC
ur|اردو|Urdu · Pakistan|طصھدٹپتبجح~مورنلہاکی~قفےسشغع||ت=ث~ج=چ~ح=خ~د=ڈذ~ر=ڑزژ~ص=ض~ط=ظ~ک=گ~ن=ں~ا=آأء~و=ؤ~ی=ئ~ہ=ھۃ|P
ps|پښتو|Pashto · Afghanistan|ضصثقفغعهخحجچ~شسیبلاتنمکگ~ظطزرذدپوژ||ت=ټ~د=ډ~ر=ړ~ز=ږ~س=ښ~ک=ګ~ن=ڼ~ی=ۍېئ~ا=آأ~ه=ة~چ=څ~ج=ځ~و=ؤ|P
# Devanagari and Bengali variants: the same InScript arrangement, listed separately
# because a Nepali speaker looks for नेपाली, not हिन्दी.
ne_inscript|नेपाली|Nepali · InScript|ौैाीूबहगदजड़~ोे्िुपरकतचट~ॉंमनवलस,.य|औऐआईऊभङघधझढञ~ओएअइउफऱखथछठ~ऑँणऩऴळशष।य़
mr_inscript|मराठी|Marathi · InScript|ौैाीूबहगदजड़~ोे्िुपरकतचट~ॉंमनवलस,.य|औऐआईऊभङघधझढञ~ओएअइउफऱखथछठ~ऑँणऩऴळशष।य़
sa_inscript|संस्कृतम्|Sanskrit · InScript|ौैाीूबहगदजड़~ोे्िुपरकतचट~ॉंमनवलस,.य|औऐआईऊभङघधझढञ~ओएअइउफऱखथछठ~ऑँणऩऴळशष।य़
as_inscript|অসমীয়া|Assamese · InScript|ৌৈাীূবহগদজড়~োে্িুপরকতচট~ংমনলস,.য|ঔঐআঈঊভঙঘধঝঢঞ~ওএঅইউফরখথছঠ~ঁণনলশষ.য়|র=ৰ~ব=ৱ|P
"""
