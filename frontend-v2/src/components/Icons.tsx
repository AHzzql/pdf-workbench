const paths: Record<string, string> = {
  text: "M6 3h8l4 4v14H6z M14 3v5h5 M9 12h6 M9 16h4",
  tables: "M3 4h18v16H3z M3 9h18 M9 4v16 M3 14h18",
  images: "M3 4h18v16H3z M3 16l5-5 4 4 3-3 6 6 M15 8h.01",
  encrypt: "M5 10h14v11H5z M8 10V6a4 4 0 0 1 8 0v4 M12 14v3",
  signatures: "M14 4a5 5 0 1 1-2 9l-7 7H2v-3l7-7a5 5 0 0 1 5-6z M16 7h.01",
  watermark: "M12 3s-7 7-7 12a7 7 0 0 0 14 0c0-5-7-12-7-12z M12 12v7",
  info: "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z M12 11v6 M12 7h.01",
  upload: "M12 17V4 M7 9l5-5 5 5 M4 15v5h16v-5",
  arrow: "M4 12h15 M13 6l6 6-6 6",
  download: "M12 3v13 M7 11l5 5 5-5 M4 18v3h16v-3",
  close: "M6 6l12 12 M6 18L18 6",
  search: "M10 4a6 6 0 1 0 0 12 6 6 0 0 0 0-12z M15 15l5 5",
  command: "M8 4a3 3 0 1 0 0 6h8a3 3 0 1 0 0-6v16a3 3 0 1 0 0-6H8a3 3 0 1 0 0 6V4z",
  user: "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8 M5 21v-2a7 7 0 0 1 14 0v2",
  left: "M14 6l-6 6 6 6",
  right: "M10 6l6 6-6 6",
  fit: "M4 9V4h5 M15 4h5v5 M20 15v5h-5 M9 20H4v-5",
  spark: "M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z",
  stop: "M7 7h10v10H7z",
  plus: "M12 5v14 M5 12h14",
  check: "M4 12l5 5L20 6",
  ticket: "M3 6h18v4a2 2 0 0 0 0 4v4H3v-4a2 2 0 0 0 0-4z M9 6v12",
};

export function Icon({
  name,
  className,
}: {
  name: string;
  className?: string;
}) {
  return (
    <svg
      className={className}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.7"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d={paths[name] ?? paths.text} />
    </svg>
  );
}