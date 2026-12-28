# mill-bundler

A [Mill](https://mill-build.org) plugin for using npm packages from Scala.js. It installs them and bundles your code with Rollup or Webpack, without a `package.json` or a bundler config to maintain. It can also build whole web pages with Vite.

`build.mill`:

```scala
//| mvnDeps:
//| - io.github.nafg.millbundler::millbundler_mill$MILL_BIN_PLATFORM:0.4.0
import mill.*
import mill.scalalib.*
import mill.scalajslib.api.ModuleKind
import io.github.nafg.millbundler.*
import io.github.nafg.millbundler.jsdeps.*

object app extends ScalaJSRollupModule {
  def scalaVersion = "3.7.4"
  def scalaJSVersion = "1.19.0"
  def moduleKind = ModuleKind.ESModule

  def jsDeps = super.jsDeps() ++ JsDeps("marked" -> "^16.0.0")
}
```

`app/src/Main.scala`:

```scala
import scala.scalajs.js
import scala.scalajs.js.annotation.JSImport

@js.native @JSImport("marked", "parse")
def markdown(source: String): String = js.native

@main def run(): Unit = println(markdown("Hello *npm*"))
```

```
$ ./mill app.devBundle
$ node out/app/devBundle.dest/out-bundle.js
<p>Hello <em>npm</em></p>
```

If a Scala.js library declares the npm packages it needs, as many facades do, you only add the library. Its npm packages are installed and bundled with the rest.

You need Mill 1.1.0 or later, and `node` and `npm` on the `PATH`. Version 0.4.0 also works with Mill 1.0.4 to 1.0.6.

## Bundling

```
./mill show app.devBundle    # fast, for development
./mill show app.prodBundle   # fully optimized Scala.js
```

`show` prints the paths of the bundle, `out-bundle.js` by default, and its source map. With Rollup, the map only exists if you [turn it on](#rollup).

## npm dependencies

Declare packages in `jsDeps`. Version strings are passed to npm unchanged.

```scala
def jsDeps = super.jsDeps() ++ JsDeps(
  dependencies = Map("marked" -> "^16.0.0"),
  devDependencies = Map("typescript" -> "*")
)
```

Keep the `super.jsDeps()` call: the bundler modules use it to add Rollup, Webpack or Vite.

A module also gets the npm packages of:

- its `moduleDeps`, transitively, if they extend one of this plugin's traits
- library jars that contain an `NPM_DEPENDENCIES` file, the format used by scalajs-bundler

A shared module that declares npm packages but isn't bundled itself can extend `ScalaJSNpmModule`.

`./mill app.printJsUpdates` lists declared packages whose version string differs from the latest on npm.

## Rollup

`ScalaJSRollupModule` produces an IIFE bundle using the `node-resolve` and `commonjs` plugins. To change that:

```scala
def rollupPlugins = super.rollupPlugins() :+ ScalaJSRollupModule.Plugin.core("terser")
def rollupOutputFormat = ScalaJSRollupModule.OutputFormat.UMD
def rollupOutputName = Some("app")
```

`Plugin.core("x")` means `@rollup/plugin-x`. For other plugins, versions or options, use `Plugin(packageName, version, Some(config))`, where `config` is a string containing the JavaScript expression to pass to the plugin.

`prodBundle` does not minify the npm code unless you add a plugin such as `terser`. Source maps are off by default. To turn them on:

```scala
def rollupCliArgs = Task.Anon { super.rollupCliArgs() :+ "--sourcemap" }
```

## Webpack

**Application:** extend `ScalaJSWebpackModule.AsApplication` in place of `ScalaJSRollupModule` to get a single bundle of your code and its npm packages, with a source map. `prodBundle` uses Webpack's production mode.

**Library:** `ScalaJSWebpackModule.AsLibrary` bundles only the npm packages and leaves the Scala.js output as a separate file. It requires `ModuleKind.CommonJSModule`. The bundle defines a global `app` (see `webpackLibraryName`) whose `require` function returns the packages, so load the files in this order:

```html
<script src="out-bundle.js"></script>
<script>var require = app.require, exports = {};</script>
<script src="main.js"></script>
```

To customize the generated Webpack configuration, override `webpackConfigJson`.

## Vite

`ScalaJSViteModule` builds a whole web page, with its HTML, CSS and assets, using [Vite](https://vite.dev):

```scala
object app extends ScalaJSViteModule {
  // ...
  def viteVersion = "8.0.13"
  def viteSources = Task.Sources("index.html", "main.js", "public", "vite.config.js")
}
```

`./mill app.viteBuild` builds the page whose `index.html` is in `viteRoot`, by default the module's directory. List every file Vite reads in `viteSources`, since a change to any other file doesn't cause a new build.

The module doesn't link your Scala.js code into the page by itself. To do that, set `moduleKind` to `ModuleKind.ESModule`, and tell Vite where the linked code is:

```scala
def vitePreparedInputs = Task(Seq(viteFullLinkJS()))
def viteEnvironment = Task(Map("SCALAJS_OUTPUT" -> viteFullLinkJS().path.toString))
```

`vite.config.js`:

```js
import { realpathSync } from "node:fs";

export default {
  resolve: { alias: { scalajs: process.env.SCALAJS_OUTPUT } },
  server: { fs: { allow: [".", realpathSync("node_modules"), process.env.SCALAJS_OUTPUT] } },
};
```

A script in the page can then `import "scalajs/main.js"`. Use `viteFastLinkJS` instead for faster linking during development. Both are copies of Scala.js's own output, placed where Vite can find the npm packages it imports.

Vite only finds npm packages in a `node_modules` directory above the files that import them, so the module creates a `node_modules` link in `viteRoot`. Add it to your `.gitignore`, along with `.vite`, where the dev server can put its cache. If there is already a real `node_modules` directory there, the build fails instead of replacing it. On Windows, creating links requires Developer Mode or administrator rights.

To run Vite's dev server, use the command that `./mill show app.viteCommand` prints. Run it in `viteRoot`, with the variables in `viteEnvironment`.

The dev server refuses to serve files outside the project, except those that `server.fs.allow` lists. The configuration above lists your linked Scala.js code, and the npm packages, whose fonts and other assets are in Mill's output directory because of the `node_modules` link.

## Tests

Mix the matching `Test` trait into a test module. The tests are bundled and then run in Node:

```scala
object app extends ScalaJSRollupModule {
  // ...
  object test extends ScalaJSTests with TestModule.Munit with ScalaJSRollupModule.Test {
    def mvnDeps = Seq(mvn"org.scalameta::munit::1.1.1")
  }
}
```

Use `ScalaJSWebpackModule.Test` for Webpack. `ScalaJSNpmModule.Test` skips bundling and lets Node load the packages directly; it requires `ModuleKind.CommonJSModule`.

## Settings

| Setting | Default |
| --- | --- |
| `npmInstallCommand` | `npm install --force` |
| `bundleFilename` | `out-bundle.js` |
| `rollupVersion` | `*` |
| `rollupPlugins` | `node-resolve`, `commonjs` |
| `rollupOutputFormat`, `rollupOutputName` | `IIFE`, no name |
| `webpackVersion`, `webpackCliVersion` | fixed in each plugin release |
| `webpackLibraryName` | none for applications, `app` for libraries |
| `viteVersion`, `viteSources` | none, must be set |
| `viteRoot` | the module's directory |
| `viteConfig` | none, so Vite looks for a config file in `viteRoot` |
| `vitePreparedInputs`, `viteEnvironment`, `viteBuildArgs` | empty |

## License

[Apache 2.0](LICENSE)
