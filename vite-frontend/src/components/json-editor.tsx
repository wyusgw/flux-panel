import { tr } from "../i18n/index.ts";
import { KeyboardEvent, useId, useMemo, useRef, useState } from "react";
import { tokenizeJson } from "@/utils/json-highlight";
import { checkJson } from "@/utils/json-diagnostics";
import { JsonMinimap } from "./json-minimap";

interface JsonEditorProps {
  value: string;
  onChange: (value: string) => void;
  ariaLabel: string;
  className?: string;
  error?: string;
}

export const JsonEditor = ({ value, onChange, ariaLabel, error, className = "h-[560px]" }: JsonEditorProps) => {
  const input = useRef<HTMLTextAreaElement>(null);
  const gutterRef = useRef<HTMLDivElement>(null);
  const layerRef = useRef<HTMLPreElement>(null);
  const errorId = useId();
  const [caret, setCaret] = useState(-1);
  const issues = useMemo(() => checkJson(value), [value]);
  const current = issues[0];
  const lineCount = value.split("\n").length;
  const { tokens, pairs } = useMemo(() => tokenizeJson(value), [value]);
  const adjacent = pairs.has(caret) ? caret : pairs.has(caret - 1) ? caret - 1 : -1;
  const partner = pairs.get(adjacent);
  const highlighted = useMemo(() => {
    let cursor = 0;
    return tokens.map(({ index, text, color }) => {
      const active = partner !== undefined && (index === adjacent || index === partner);
      const parts = [];
      let start = 0;
      while (cursor < issues.length) {
        const issue = issues[cursor];
        // 文末缺少闭合符号时，标记最后一个字符，不往编辑内容里插入字符。
        const offset = Math.min(issue.offset, value.length - 1);
        if (offset >= index + text.length) break;
        cursor++;
        const from = Math.max(start, offset - index);
        const end = Math.min(text.length, offset - index + Math.max(1, issue.length));
        if (end <= from) continue;
        parts.push(text.slice(start, from), <span key={from} className="underline decoration-danger decoration-wavy underline-offset-2">{text.slice(from, end)}</span>);
        start = end;
      }
      if (!color && !parts.length) return text;
      return <span key={index} className={active ? `${color} bg-default-400/20 outline outline-1 outline-current` : color}>{parts}{text.slice(start)}</span>;
    });
  }, [tokens, adjacent, partner, issues, value.length]);

  const updateCaret = (field: HTMLTextAreaElement) => {
    setCaret(field.selectionStart === field.selectionEnd ? field.selectionStart : -1);
  };

  const change = (field: HTMLTextAreaElement) => {
    updateCaret(field);
    onChange(field.value);
  };

  const syncScroll = () => {
    const { scrollTop, scrollLeft } = input.current!;
    gutterRef.current!.scrollTop = scrollTop;
    layerRef.current!.scrollTop = scrollTop;
    layerRef.current!.scrollLeft = scrollLeft;
  };

  const handleKeyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    if (event.key !== "Tab" || event.shiftKey) return;
    event.preventDefault();
    event.stopPropagation();
    const target = event.currentTarget;
    target.setRangeText("  ", target.selectionStart, target.selectionEnd, "end");
    change(target);
  };

  const textClass = "m-0 p-0 font-mono text-[13px] leading-5 whitespace-pre";

  return (
    <div className={`flex flex-col overflow-hidden border-t border-default-200 ${className}`}>
      <div className="flex min-h-0 flex-1">
        <div ref={gutterRef} aria-hidden="true" className="w-9 sm:w-12 shrink-0 select-none overflow-hidden pr-2 sm:pr-4 text-right font-mono text-[13px] leading-5 text-default-400">
          {Array.from({ length: lineCount }, (_, i) => <div key={i}>{i + 1}</div>)}
        </div>
        <div className="relative min-w-0 flex-1">
          <pre ref={layerRef} aria-hidden="true" className={`pointer-events-none absolute inset-0 overflow-hidden text-foreground ${textClass}`}>{highlighted}{"\n"}</pre>
          <textarea
            ref={input}
            aria-label={ariaLabel}
            aria-invalid={!!(current || error)}
            aria-describedby={current || error ? errorId : undefined}
            value={value}
            onSelect={e => updateCaret(e.currentTarget)}
            onFocus={e => updateCaret(e.currentTarget)}
            onBlur={() => setCaret(-1)}
            onChange={e => change(e.currentTarget)}
            onScroll={syncScroll}
            onKeyDown={handleKeyDown}
            spellCheck={false}
            autoComplete="off"
            autoCapitalize="off"
            wrap="off"
            className={`json-editor-input absolute inset-0 h-full w-full resize-none overflow-auto border-0 bg-transparent text-transparent caret-foreground outline-none selection:bg-primary/30 ${textClass}`}
          />
        </div>
        <JsonMinimap input={input} issues={issues}>{highlighted}</JsonMinimap>
      </div>
      {(current || error) && (
        <span id={errorId} className="sr-only">
          {current ? tr("第 {0} 行，第 {1} 列 · {2}", current.line, current.column, current.message) : error}
        </span>
      )}
    </div>
  );
};
