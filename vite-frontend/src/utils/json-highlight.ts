// 编辑中允许字符串尚未闭合，字符串里的括号不参与配对。
const TOKEN = /("(?:\\[^\r\n]|[^"\\\r\n])*(?:"(\s*:)?)?)|\b(true|false|null)\b|(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)|([{}[\]])/g;
const brackets = [
  "text-amber-600 dark:text-yellow-300",
  "text-purple-600 dark:text-purple-300",
  "text-cyan-700 dark:text-cyan-300",
];

export function tokenizeJson(text: string) {
  const tokens: { index: number; text: string; color: string }[] = [];
  const pairs = new Map<number, number>();
  const stack: number[] = [];
  let last = 0;
  for (const match of text.matchAll(TOKEN)) {
    const index = match.index!;
    if (index > last) tokens.push({ index: last, text: text.slice(last, index), color: "" });
    let color: string;
    if (match[5]) {
      const char = match[5];
      if (char === '[' || char === '{') {
        color = brackets[stack.length % brackets.length];
        stack.push(index);
      } else {
        const start = stack.pop();
        if (start !== undefined && text[start] === (char === ']' ? '[' : '{')) {
          pairs.set(start, index);
          pairs.set(index, start);
          color = brackets[stack.length % brackets.length];
        } else {
          color = "text-danger";
        }
      }
    } else if (match[1]) {
      color = match[2] ? "text-sky-600 dark:text-sky-300" : "text-orange-600 dark:text-orange-300";
    } else {
      color = match[3] ? "text-blue-600 dark:text-blue-400" : "text-emerald-700 dark:text-emerald-300";
    }
    tokens.push({ index, text: match[0], color });
    last = index + match[0].length;
  }
  if (last < text.length) tokens.push({ index: last, text: text.slice(last), color: "" });
  return { tokens, pairs };
}
