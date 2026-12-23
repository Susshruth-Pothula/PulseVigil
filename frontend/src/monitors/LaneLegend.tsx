export function LaneLegend() {
  return (
    <ul>
      <li>
        <i className="up" /> Up
      </li>
      <li>
        <i className="down" /> Down
      </li>
      <li>
        <i className="held-up" /> <i className="held-down" /> No check, the last result still counts
      </li>
      <li>
        <i className="none" /> No recent result, or no majority
      </li>
    </ul>
  )
}
