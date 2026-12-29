# mill-bundler

A [Mill](https://mill-build.org) plugin for using npm packages from Scala.js. It installs them and bundles your code with Rollup or Webpack, without a `package.json` or a bundler config to maintain.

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

Keep the `super.jsDeps()` call: the bundler modules use it to add Rollup or Webpack.

A module also gets the npm packages of:

- its `moduleDeps`, transitively, if they extend one of this plugin's traits
- library jars that contain an `NPM_DEPENDENCIES` file, the format used by scalajs-bundler

A shared module that declares npm packages but isn't bundled itself can extend `ScalaJSNpmModule`.

`./mill app.printJsUpdates` lists declared packages whose version string differs from the latest on npm.

### Lockfile

Most npm packages declare their own dependencies as version ranges, so even with exact versions in `jsDeps`, the same commit could install different packages next year. To prevent that, the build records the exact version of every npm package it installs in a `package-lock.json` in the module's directory. Commit that file.

- Builds install the versions in the lockfile.
- When the module's npm dependencies change, the next build updates the lockfile, keeping the other versions where it can. Commit it with your change.
- On CI, the build fails if the lockfile is missing or doesn't match.
- To get newer versions of everything your ranges allow, delete the lockfile and build again.

Each module that installs npm packages has its own lockfile, including test modules. Some modules share a directory, such as cross modules, or an sbt-style module and its tests. Their file names say which module they are for, as in `package-lock-2.13.16.json` or `package-lock-test.json`.

To keep the file somewhere else, override `npmLockfile`. You have to do that if the directory has a `package.json` of its own, for example for development tools, since `package-lock.json` is then that project's lockfile.

`npmLockfileMode` decides what a build does with the lockfile: `Update` it, only `Check` it, or `Off` to do without one:

```scala
def npmLockfileMode = ScalaJSNpmModule.LockfileMode.Off
```

By default it is `Check` when `isCI` is true, and `Update` otherwise. `isCI` looks for the environment variable `CI=true`. If your CI is different, override it. Test modules don't take these settings from the module they test, so put them in a trait that both extend:

```scala
trait NpmSettings extends ScalaJSNpmModule {
  def isCI = Task.Input(Task.env.contains("JENKINS_URL"))
}
```

To pass more options to npm, add them to `npmInstallCommand`. Don't replace the whole command: in `Check` mode it is `npm ci`, which is what fails if the lockfile doesn't match.

```scala
def npmInstallCommand = super.npmInstallCommand() :+ "--registry=https://npm.example.com"
```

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

If your tests need `document` or `window`, also mix in `ScalaJSBundleModule.JsdomTest`, which runs them in [jsdom](https://github.com/jsdom/jsdom):

```scala
object test
    extends ScalaJSTests
    with TestModule.Munit
    with ScalaJSRollupModule.Test
    with ScalaJSBundleModule.JsdomTest
```

The default jsdom version needs Node 22.22.2+, 24.15+ or 26+. For an older Node, override `jsdomVersion`.

## Settings

| Setting | Default |
| --- | --- |
| `npmLockfile` | `package-lock.json` in the module's directory |
| `npmLockfileMode` | `Check` on CI, `Update` elsewhere |
| `isCI` | whether `CI` is `true` in the environment |
| `npmInstallCommand` | `npm install --force`, or `npm ci --force` in `Check` mode |
| `bundleFilename` | `out-bundle.js` |
| `rollupVersion` | `*` |
| `rollupPlugins` | `node-resolve`, `commonjs` |
| `rollupOutputFormat`, `rollupOutputName` | `IIFE`, no name |
| `webpackVersion`, `webpackCliVersion` | fixed in each plugin release |
| `webpackLibraryName` | none for applications, `app` for libraries |
| `jsdomVersion` | fixed in each plugin release |

## License

[Apache 2.0](LICENSE)
