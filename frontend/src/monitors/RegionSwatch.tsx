import { regionClass } from './regionColour.ts'

export function RegionSwatch({ regions, region }: { regions: string[]; region: string }) {
  return <i className={`region-swatch ${regionClass(regions, region)}`} aria-hidden="true" />
}
