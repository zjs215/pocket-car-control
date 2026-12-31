import fs from 'node:fs'
import path from 'node:path'

export function readPageStyles(pagePath) {
  const source = fs.readFileSync(pagePath, 'utf8')
  const [, style] = source.match(/<style>([\s\S]*?)<\/style>/)
  return expandImports(style, path.dirname(pagePath))
}

function expandImports(css, directory) {
  return css.replace(/@import\s+['"]([^'"]+)['"]\s*;/g, (_, name) => {
    const file = path.resolve(directory, name)
    return expandImports(fs.readFileSync(file, 'utf8'), path.dirname(file))
  })
}
