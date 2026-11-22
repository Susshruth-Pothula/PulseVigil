import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterEach } from 'vitest'

// remove whatever the last test rendered
afterEach(() => cleanup())
