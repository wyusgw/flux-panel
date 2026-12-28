import { tr } from "../i18n/index.ts";
import { printParseErrorCode, visit } from "jsonc-parser";

const messages = {
  InvalidSymbol: tr("无效的 JSON 符号"),
  InvalidNumberFormat: tr("数字格式错误"),
  PropertyNameExpected: tr("属性名需要使用双引号"),
  ValueExpected: tr("缺少 JSON 值"),
  ColonExpected: tr("属性名后缺少冒号 :"),
  CommaExpected: tr("缺少逗号 ,"),
  CloseBraceExpected: tr("缺少右花括号 }"),
  CloseBracketExpected: tr("缺少右方括号 ]"),
  EndOfFileExpected: tr("JSON 末尾存在多余内容"),
  InvalidCommentToken: tr("JSON 不支持注释"),
  UnexpectedEndOfComment: tr("注释未闭合"),
  UnexpectedEndOfString: tr("字符串缺少结束引号"),
  UnexpectedEndOfNumber: tr("数字不完整"),
  InvalidUnicode: tr("Unicode 转义无效"),
  InvalidEscapeCharacter: tr("转义字符无效"),
  InvalidCharacter: tr("字符串中存在无效字符"),
  "<unknown ParseErrorCode>": tr("JSON 语法错误"),
};

export interface JsonIssue {
  offset: number;
  length: number;
  line: number;
  column: number;
  message: string;
}

export function checkJson(text: string): JsonIssue[] {
  const issues: JsonIssue[] = [];
  let previous = -1;
  let comma: JsonIssue | undefined;
  try {
    visit(text, {
      onSeparator(char, offset, length, line, column) {
        if (char === ',') {
          comma = { offset, length, line: line + 1, column: column + 1, message: tr("最后一项后不能有逗号") };
        }
      },
      onError(code, offset, length, line, column) {
        // 解析器可能在同一位置报告多个连带错误。
        if (offset === previous) return;
        previous = offset;
        let message = messages[printParseErrorCode(code)];
        if (text[offset] === '}' || text[offset] === ']') {
          if (comma && !text.slice(comma.offset + 1, offset).trim()) {
            issues.push(comma);
            return;
          }
          if (message === messages.PropertyNameExpected || message === messages.CommaExpected) {
            message = tr("右括号不匹配");
          }
        }
        issues.push({ offset, length, line: line + 1, column: column + 1, message });
      },
    }, { disallowComments: true, allowTrailingComma: false });
  } catch (error) {
    if (!(error instanceof RangeError)) throw error;
    return [{ offset: 0, length: 0, line: 1, column: 1, message: tr("嵌套层级过多，无法检查") }];
  }
  return issues;
}
