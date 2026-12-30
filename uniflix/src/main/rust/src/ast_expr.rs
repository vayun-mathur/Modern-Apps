//! Expression and operator AST nodes for the `UniFlix` JavaScript engine.

use crate::ast::{Param, Pattern, PropKey, Stmt};

/// Object literal property entry.
#[derive(Debug, Clone)]
pub enum ObjectProp {
    /// Key-value property (`k: v`, shorthand `k`, or method `k(...) {}`).
    Prop {
        /// Property key.
        key: PropKey,
        /// Property value expression.
        value: Expr,
    },
    /// Object spread (`...expr`).
    Spread(Expr),
}

/// Array literal element entry.
#[derive(Debug, Clone)]
pub enum ArrayElem {
    /// Normal expression element.
    Expr(Expr),
    /// Spread element (`...expr`).
    Spread(Expr),
    /// Elided hole (`[,]`).
    Hole,
}

/// Call argument entry.
#[derive(Debug, Clone)]
pub enum CallArg {
    /// Normal argument expression.
    Expr(Expr),
    /// Spread argument (`...expr`).
    Spread(Expr),
}

/// Arrow function body (either a single expression or a block).
#[derive(Debug, Clone)]
pub enum ArrowBody {
    /// Concise expression body (`x => x + 1`).
    Expr(Box<Expr>),
    /// Block body (`x => { return x + 1; }`).
    Block(Vec<Stmt>),
}

/// Expression AST node.
#[derive(Debug, Clone)]
pub enum Expr {
    /// `undefined`
    Undefined,
    /// `null`
    Null,
    /// Boolean literal.
    Bool(bool),
    /// Numeric literal.
    Number(f64),
    /// String literal.
    Str(String),
    /// Regular expression literal.
    Regex {
        /// Pattern body.
        pattern: String,
        /// Flag string.
        flags: String,
    },
    /// Template literal: `quasis.len() == exprs.len() + 1`.
    Template {
        /// Static string chunks.
        quasis: Vec<String>,
        /// Interpolated expressions.
        exprs: Vec<Expr>,
    },
    /// Identifier reference.
    Ident(String),
    /// `this`
    This,
    /// Array literal `[ ... ]`.
    Array(Vec<ArrayElem>),
    /// Object literal `{ ... }`.
    Object(Vec<ObjectProp>),
    /// Function expression `function [name](params) { body }`.
    Function {
        /// Optional internal binding name (for recursion).
        name: Option<String>,
        /// Formal parameters.
        params: Vec<Param>,
        /// Function body statements.
        body: Vec<Stmt>,
        /// True for `async function`.
        is_async: bool,
    },
    /// Arrow function `(params) => body`.
    Arrow {
        /// Formal parameters.
        params: Vec<Param>,
        /// Concise or block body.
        body: ArrowBody,
        /// True for `async (...) => ...`.
        is_async: bool,
    },
    /// Unary prefix operator.
    Unary {
        /// Operator kind.
        op: UnaryOp,
        /// Operand expression.
        expr: Box<Expr>,
    },
    /// Prefix or postfix `++`/`--`.
    Update {
        /// Operator kind.
        op: UpdateOp,
        /// True for prefix (`++x`), false for postfix (`x++`).
        prefix: bool,
        /// Target expression.
        expr: Box<Expr>,
    },
    /// Binary operator expression.
    Binary {
        /// Operator kind.
        op: BinaryOp,
        /// Left operand.
        left: Box<Expr>,
        /// Right operand.
        right: Box<Expr>,
    },
    /// Short-circuiting logical operator (`&&`, `||`, `??`).
    Logical {
        /// Operator kind.
        op: LogicalOp,
        /// Left operand.
        left: Box<Expr>,
        /// Right operand.
        right: Box<Expr>,
    },
    /// Assignment expression (`target op= value`).
    Assign {
        /// Operator kind.
        op: AssignOp,
        /// Left-hand target.
        left: AssignTarget,
        /// Right-hand value.
        right: Box<Expr>,
    },
    /// Ternary conditional `cond ? then_expr : else_expr`.
    Conditional {
        /// Condition expression.
        cond: Box<Expr>,
        /// True branch expression.
        then_expr: Box<Expr>,
        /// False branch expression.
        else_expr: Box<Expr>,
    },
    /// Property access `obj.prop` or `obj[prop]` (optionally `?.`).
    Member {
        /// Receiver object expression.
        object: Box<Expr>,
        /// Property key.
        property: MemberProp,
        /// True for optional chaining (`?.`).
        optional: bool,
    },
    /// Function or method call `callee(args...)` (optionally `?.()`).
    Call {
        /// Callee expression.
        callee: Box<Expr>,
        /// Argument list.
        args: Vec<CallArg>,
        /// True for optional call (`?.()`).
        optional: bool,
    },
    /// Constructor call `new callee(args...)`.
    New {
        /// Constructor expression.
        callee: Box<Expr>,
        /// Argument list.
        args: Vec<CallArg>,
    },
    /// Comma sequence expression `(a, b, c)`.
    Sequence(Vec<Expr>),
}

/// Property key in a member access expression.
#[derive(Debug, Clone)]
pub enum MemberProp {
    /// Static dot property (`obj.prop`).
    Ident(String),
    /// Computed bracket property (`obj[expr]`).
    Computed(Box<Expr>),
}

/// Target of an assignment expression.
#[derive(Debug, Clone)]
pub enum AssignTarget {
    /// Simple identifier.
    Ident(String),
    /// Member expression (`obj.k` or `obj[k]`).
    Member {
        /// Object expression.
        object: Box<Expr>,
        /// Property key.
        property: MemberProp,
    },
    /// Destructuring assignment pattern (`[a, b] = ...`, `({a} = ...)`).
    Pattern(Pattern),
}

/// Unary prefix operators.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UnaryOp {
    /// `+x`
    Plus,
    /// `-x`
    Minus,
    /// `!x`
    Not,
    /// `~x`
    BitNot,
    /// `typeof x`
    Typeof,
    /// `void x`
    Void,
    /// `delete x`
    Delete,
}

/// Increment / decrement operators.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UpdateOp {
    /// `++`
    Inc,
    /// `--`
    Dec,
}

/// Binary operators.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BinaryOp {
    /// `+`
    Add,
    /// `-`
    Sub,
    /// `*`
    Mul,
    /// `/`
    Div,
    /// `%`
    Mod,
    /// `**`
    Pow,
    /// `==`
    Eq,
    /// `!=`
    NotEq,
    /// `===`
    StrictEq,
    /// `!==`
    StrictNotEq,
    /// `<`
    Lt,
    /// `<=`
    LtEq,
    /// `>`
    Gt,
    /// `>=`
    GtEq,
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
    /// `in`
    In,
    /// `instanceof`
    Instanceof,
}

/// Short-circuiting logical operators.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LogicalOp {
    /// `&&`
    And,
    /// `||`
    Or,
    /// `??`
    Nullish,
}

/// Assignment operators.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AssignOp {
    /// `=`
    Assign,
    /// `+=`
    Add,
    /// `-=`
    Sub,
    /// `*=`
    Mul,
    /// `/=`
    Div,
    /// `%=`
    Mod,
    /// `**=`
    Pow,
    /// `<<=`
    Shl,
    /// `>>=`
    Shr,
    /// `>>>=`
    UShr,
    /// `&=`
    BitAnd,
    /// `|=`
    BitOr,
    /// `^=`
    BitXor,
    /// `&&=`
    And,
    /// `||=`
    Or,
    /// `??=`
    Nullish,
}
