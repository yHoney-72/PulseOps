export default function BrandMark({ size = 19, className = '' }) {
  return (
    <span className={`pulseops-brand-mark ${className}`.trim()} aria-hidden="true">
      <img src="/favicon.svg" width={size} height={size} alt="" />
    </span>
  );
}
