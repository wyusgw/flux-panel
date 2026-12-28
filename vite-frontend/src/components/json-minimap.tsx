import { tr } from "../i18n/index.ts";
import { useEffect, useLayoutEffect, useRef, useState, type PointerEvent, type ReactNode, type RefObject } from "react";
import type { JsonIssue } from "@/utils/json-diagnostics";

interface Props {
  input: RefObject<HTMLTextAreaElement>;
  issues: JsonIssue[];
  children: ReactNode;
}

const MIN_WIDTH = 24;

function MinimapDivider({ map, onResize }: {
  map: RefObject<HTMLDivElement>;
  onResize: (width?: number) => void;
}) {
  const start = useRef({ x: 0, width: 0 });
  const [bounds, setBounds] = useState({ width: MIN_WIDTH, max: MIN_WIDTH });

  useEffect(() => {
    const panel = map.current!;
    const editor = panel.parentElement!;
    const measure = () => setBounds({
      width: panel.offsetWidth,
      max: Math.max(MIN_WIDTH, Math.floor(editor.clientWidth * 0.35)),
    });
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(panel);
    observer.observe(editor);
    return () => observer.disconnect();
  }, [map]);

  const resize = (width: number) => onResize(Math.max(MIN_WIDTH, Math.min(bounds.max, Math.round(width))));

  return (
    <div className="relative z-10 w-0 shrink-0">
      <div role="separator" tabIndex={0} aria-orientation="vertical" aria-label={tr("代码缩图宽度")}
        aria-valuemin={MIN_WIDTH} aria-valuemax={bounds.max} aria-valuenow={bounds.width}
        aria-valuetext={tr("{0} 像素", bounds.width)} title={tr("左右拖动调整缩图宽度，双击恢复默认")}
        className="group absolute inset-y-0 -left-1 flex w-2 cursor-ew-resize touch-none select-none justify-center outline-none"
        onPointerDown={event => {
          if (event.button !== 0 || !event.isPrimary) return;
          event.preventDefault();
          event.currentTarget.setPointerCapture(event.pointerId);
          start.current = { x: event.clientX, width: map.current!.offsetWidth };
        }}
        onPointerMove={event => {
          if (event.currentTarget.hasPointerCapture(event.pointerId)) {
            resize(start.current.width + start.current.x - event.clientX);
          }
        }}
        onDoubleClick={() => onResize()}
        onKeyDown={event => {
          if (event.key === 'ArrowLeft') resize(bounds.width + 8);
          else if (event.key === 'ArrowRight') resize(bounds.width - 8);
          else if (event.key === 'Home') onResize();
          else return;
          event.preventDefault();
        }}
      >
        <span className="w-0.5 bg-transparent group-hover:bg-primary/70 group-focus-visible:bg-primary group-active:bg-primary" />
      </div>
    </div>
  );
}

export function JsonMinimap({ input, issues, children }: Props) {
  const [width, setWidth] = useState<number>();
  const map = useRef<HTMLDivElement>(null);
  const viewport = useRef<HTMLDivElement>(null);
  const thumb = useRef<HTMLDivElement>(null);
  const dragOffset = useRef(0);

  useLayoutEffect(() => {
    const field = input.current!;
    const rail = map.current!;
    const slider = thumb.current!;
    const marker = viewport.current!;
    const sync = () => {
      const height = rail.clientHeight;
      const scale = Math.min(0.16, height / field.scrollHeight);
      const maxScroll = field.scrollHeight - field.clientHeight;
      rail.style.setProperty('--map-scale', String(scale));
      marker.style.height = field.clientHeight * scale + 'px';
      marker.style.transform = `translateY(${field.scrollTop * scale}px)`;
      slider.hidden = marker.hidden = maxScroll <= 0;
      if (maxScroll > 0) {
        const size = Math.max(20, height * field.clientHeight / field.scrollHeight);
        slider.style.height = size + 'px';
        slider.style.transform = `translateY(${field.scrollTop / maxScroll * (height - size)}px)`;
      }
    };
    sync();
    const observer = new ResizeObserver(sync);
    observer.observe(field);
    field.addEventListener('scroll', sync);
    return () => {
      observer.disconnect();
      field.removeEventListener('scroll', sync);
    };
  }, [input, issues]);

  const scrollTo = (event: PointerEvent<HTMLDivElement>) => {
    const rail = event.currentTarget;
    const field = input.current!;
    const y = event.clientY - rail.getBoundingClientRect().top - dragOffset.current;
    const scale = rail === map.current
      ? Number(rail.style.getPropertyValue('--map-scale'))
      : (rail.clientHeight - thumb.current!.getBoundingClientRect().height) / (field.scrollHeight - field.clientHeight);
    if (scale > 0) field.scrollTop = y / scale;
  };

  const handlers = {
    onPointerDown(event: PointerEvent<HTMLDivElement>) {
      if (!event.isPrimary || event.button !== 0 || thumb.current!.hidden) return;
      event.preventDefault();
      event.currentTarget.setPointerCapture(event.pointerId);
      const handle = event.currentTarget === map.current ? viewport.current! : thumb.current!;
      const box = handle.getBoundingClientRect();
      dragOffset.current = event.target === handle ? event.clientY - box.top : box.height / 2;
      scrollTo(event);
    },
    onPointerMove(event: PointerEvent<HTMLDivElement>) {
      if (event.currentTarget.hasPointerCapture(event.pointerId)) scrollTo(event);
    },
  };

  return (
    <>
      <MinimapDivider map={map} onResize={setWidth} />
      <div ref={map} aria-hidden="true" {...handlers}
        style={{ width: width ?? 'min(12%, 8rem)', minWidth: MIN_WIDTH, maxWidth: '35%' }}
        className="group/map relative shrink-0 cursor-pointer touch-none select-none overflow-hidden border-l border-default-200/60">
        <pre className="pointer-events-none absolute left-0 top-0 m-0 origin-top-left whitespace-pre font-mono text-[13px] leading-5"
          style={{ transform: 'scale(0.16, var(--map-scale))' }}>{children}</pre>
        <div ref={viewport} className="absolute inset-x-0 top-0 cursor-grab bg-default-500/25 opacity-0 group-hover/map:opacity-100 group-active/map:opacity-100 active:cursor-grabbing" />
        {issues.map((issue, i) => (
          <span key={i} className="pointer-events-none absolute right-0 h-0.5 w-full bg-danger/80"
            style={{ top: `calc(${(issue.line - 1) * 1.25}rem * var(--map-scale))` }} />
        ))}
      </div>
      <div aria-hidden="true" className="relative w-2 sm:w-[13px] shrink-0 touch-none select-none border-l border-default-200/60" {...handlers}>
        <div ref={thumb} className="absolute inset-x-0 top-0 bg-default-500/45 hover:bg-default-500/65 active:bg-default-500/80" />
      </div>
    </>
  );
}
