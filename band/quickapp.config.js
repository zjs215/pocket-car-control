module.exports = {
  cli: {
    optimizeCssAttr: false
  },
  postHook(config) {
    const current = config && config.optimization && config.optimization.minimizer && config.optimization.minimizer[0]
    if (current && typeof current.constructor === 'function') {
      // Enable SWC lexical identifier mangling (matching aiot-toolkit production defaults)
      // so Lite RPK single-page JS entries stay well under the 256 KB unpack limit on
      // Xiaomi Smart Band 11 NFC (miwear.watch.q66) without touching object property keys,
      // BandMessage protocol fields, or console/diagnostic logs.
      config.optimization.minimizer = [
        new current.constructor({
          minimizerOptions: {
            module: true,
            mangle: true,
            compress: {}
          }
        })
      ]
    }
  }
}
