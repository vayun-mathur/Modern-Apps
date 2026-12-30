//! Token definitions produced by the JavaScript lexer.

/// Source location for diagnostics.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Span {
    /// 1-based line number.
    pub line: usize,
    /// 1-based column number.
    pub col: usize,
}

/// One lexical token together with its source span and ASI newline flag.
#[derive(Debug, Clone, PartialEq)]
pub struct Token {
    /// Token variant and payload.
    pub kind: TokenKind,
    /// 1-based source coordinates.
    pub span: Span,
    /// True when at least one line terminator appeared between the previous token and this one.
    pub line_before: bool,
}

/// Token kinds covering the ECMAScript subset used by `UniFlix` plugins.
#[derive(Debug, Clone, PartialEq)]
pub enum TokenKind {
    /// Identifier (including contextual keywords like `async`, `of`, `from`).
    Ident(String),
    /// Numeric literal.
    Number(f64),
    /// String literal.
    Str(String),
    /// Template literal without substitutions (`` `abc` ``).
    TemplateNoSub(String),
    /// Leading chunk of a template literal (`` `abc${ ``).
    TemplateHead(String),
    /// Middle chunk of a template literal (`` }abc${ ``).
    TemplateMiddle(String),
    /// Trailing chunk of a template literal (`` }abc` ``).
    TemplateTail(String),
    /// Regular expression literal `/pattern/flags`.
    Regex {
        /// Raw pattern between the slashes.
        pattern: String,
        /// Flag letters following the closing slash.
        flags: String,
    },
    /// Keyword token.
    Kw(Keyword),
    /// Punctuator or operator token.
    Punct(Punct),
    /// End of input.
    Eof,
}

/// Reserved ECMAScript keywords.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Keyword {
    /// `var`
    Var,
    /// `let`
    Let,
    /// `const`
    Const,
    /// `function`
    Function,
    /// `return`
    Return,
    /// `if`
    If,
    /// `else`
    Else,
    /// `while`
    While,
    /// `do`
    Do,
    /// `for`
    For,
    /// `in`
    In,
    /// `of`
    Of,
    /// `break`
    Break,
    /// `continue`
    Continue,
    /// `switch`
    Switch,
    /// `case`
    Case,
    /// `default`
    Default,
    /// `try`
    Try,
    /// `catch`
    Catch,
    /// `finally`
    Finally,
    /// `throw`
    Throw,
    /// `new`
    New,
    /// `typeof`
    Typeof,
    /// `void`
    Void,
    /// `delete`
    Delete,
    /// `instanceof`
    Instanceof,
    /// `this`
    This,
    /// `true`
    True,
    /// `false`
    False,
    /// `null`
    Null,
    /// `async`
    Async,
    /// `await`
    Await,
}

impl Keyword {
    /// Maps a source identifier to its keyword enum variant, if any.
    pub fn from_ident(s: &str) -> Option<Self> {
        match s {
            "var" => Some(Self::Var),
            "let" => Some(Self::Let),
            "const" => Some(Self::Const),
            "function" => Some(Self::Function),
            "return" => Some(Self::Return),
            "if" => Some(Self::If),
            "else" => Some(Self::Else),
            "while" => Some(Self::While),
            "do" => Some(Self::Do),
            "for" => Some(Self::For),
            "in" => Some(Self::In),
            "of" => Some(Self::Of),
            "break" => Some(Self::Break),
            "continue" => Some(Self::Continue),
            "switch" => Some(Self::Switch),
            "case" => Some(Self::Case),
            "default" => Some(Self::Default),
            "try" => Some(Self::Try),
            "catch" => Some(Self::Catch),
            "finally" => Some(Self::Finally),
            "throw" => Some(Self::Throw),
            "new" => Some(Self::New),
            "typeof" => Some(Self::Typeof),
            "void" => Some(Self::Void),
            "delete" => Some(Self::Delete),
            "instanceof" => Some(Self::Instanceof),
            "this" => Some(Self::This),
            "true" => Some(Self::True),
            "false" => Some(Self::False),
            "null" => Some(Self::Null),
            "async" => Some(Self::Async),
            "await" => Some(Self::Await),
            _ => None,
        }
    }

    /// Canonical source spelling of the keyword (used for property keys like `obj.default`).
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Var => "var",
            Self::Let => "let",
            Self::Const => "const",
            Self::Function => "function",
            Self::Return => "return",
            Self::If => "if",
            Self::Else => "else",
            Self::While => "while",
            Self::Do => "do",
            Self::For => "for",
            Self::In => "in",
            Self::Of => "of",
            Self::Break => "break",
            Self::Continue => "continue",
            Self::Switch => "switch",
            Self::Case => "case",
            Self::Default => "default",
            Self::Try => "try",
            Self::Catch => "catch",
            Self::Finally => "finally",
            Self::Throw => "throw",
            Self::New => "new",
            Self::Typeof => "typeof",
            Self::Void => "void",
            Self::Delete => "delete",
            Self::Instanceof => "instanceof",
            Self::This => "this",
            Self::True => "true",
            Self::False => "false",
            Self::Null => "null",
            Self::Async => "async",
            Self::Await => "await",
        }
    }
}

/// Punctuators and operators.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Punct {
    /// `(`
    LParen,
    /// `)`
    RParen,
    /// `{`
    LBrace,
    /// `}`
    RBrace,
    /// `[`
    LBracket,
    /// `]`
    RBracket,
    /// `.`
    Dot,
    /// `?.`
    QuestionDot,
    /// `...`
    DotDotDot,
    /// `;`
    Semicolon,
    /// `,`
    Comma,
    /// `:`
    Colon,
    /// `?`
    Question,
    /// `=>`
    Arrow,
    /// `+`
    Plus,
    /// `-`
    Minus,
    /// `*`
    Star,
    /// `/`
    Slash,
    /// `%`
    Percent,
    /// `**`
    StarStar,
    /// `++`
    PlusPlus,
    /// `--`
    MinusMinus,
    /// `<<`
    Shl,
    /// `>>`
    Shr,
    /// `>>>`
    UShr,
    /// `&`
    BitAnd,
    /// `|`
    BitOr,
    /// `^`
    BitXor,
    /// `~`
    BitNot,
    /// `!`
    Not,
    /// `&&`
    AndAnd,
    /// `||`
    OrOr,
    /// `??`
    Nullish,
    /// `==`
    EqEq,
    /// `!=`
    NotEq,
    /// `===`
    EqEqEq,
    /// `!==`
    NotEqEq,
    /// `<`
    Lt,
    /// `<=`
    LtEq,
    /// `>`
    Gt,
    /// `>=`
    GtEq,
    /// `=`
    Eq,
    /// `+=`
    PlusEq,
    /// `-=`
    MinusEq,
    /// `*=`
    StarEq,
    /// `/=`
    SlashEq,
    /// `%=`
    PercentEq,
    /// `**=`
    StarStarEq,
    /// `<<=`
    ShlEq,
    /// `>>=`
    ShrEq,
    /// `>>>=`
    UShrEq,
    /// `&=`
    BitAndEq,
    /// `|=`
    BitOrEq,
    /// `^=`
    BitXorEq,
    /// `&&=`
    AndAndEq,
    /// `||=`
    OrOrEq,
    /// `??=`
    NullishEq,
}
