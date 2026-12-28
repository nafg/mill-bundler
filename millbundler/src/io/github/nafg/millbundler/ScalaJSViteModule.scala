package io.github.nafg.millbundler

import io.github.nafg.millbundler.jsdeps.{JsDeps, ScalaJSNpmModule}

import mill.*
import mill.api.BuildCtx

/** Builds the web page whose `index.html` is in [[viteRoot]]. To use the
  * module's Scala.js code in it, add [[viteFastLinkJS]] or [[viteFullLinkJS]]
  * to [[vitePreparedInputs]].
  */
//noinspection ScalaUnusedSymbol,ScalaWeakerAccess
trait ScalaJSViteModule extends ScalaJSNpmModule {
  def viteVersion: T[String]

  override def jsDeps = Task {
    super.jsDeps() ++ JsDeps(devDependencies = Map("vite" -> viteVersion()))
  }

  def viteRoot: T[os.Path] = Task(moduleDir)

  /** Every project file that Vite reads: sources, configuration and assets.
    * [[viteBuild]] only notices changes to these and [[vitePreparedInputs]].
    */
  def viteSources: T[Seq[PathRef]]

  /** Vite looks for a config file in [[viteRoot]] when this is not set. */
  def viteConfig: T[Option[PathRef]] = Task(None)

  /** Generated files that have to exist before Vite runs. */
  def vitePreparedInputs: T[Seq[PathRef]] = Task(Seq.empty[PathRef])

  // Vite looks for npm packages in the directories above the importing file, so
  // they have to be above the linked files too
  private def copyLinkedJS = Task.Anon { (linked: os.Path) =>
    linkNodeModules()
    os.copy(linked, Task.dest / "js")
    PathRef(Task.dest / "js")
  }

  /** The directory of [[fastLinkJS]]'s output, copied to where Vite can resolve
    * the npm packages it imports.
    */
  def viteFastLinkJS: T[PathRef] = Task(copyLinkedJS()(fastLinkJS().dest.path))

  /** Like [[viteFastLinkJS]], for [[fullLinkJS]]. */
  def viteFullLinkJS: T[PathRef] = Task(copyLinkedJS()(fullLinkJS().dest.path))

  def viteEnvironment: T[Map[String, String]] = Task(Map.empty[String, String])

  def viteBuildArgs: T[Seq[String]] = Task(Seq.empty[String])

  private def prepareVite = Task.Anon {
    vitePreparedInputs()

    val nodeModules = npmInstall().path / "node_modules"
    val link = viteRoot() / "node_modules"
    BuildCtx.withFilesystemCheckerDisabled {
      if (!os.isLink(link) || os.readLink.absolute(link) != nodeModules) {
        if (os.isLink(link)) os.remove(link)
        else if (os.exists(link))
          throw new IllegalStateException(
            s"$link has to be a link to $nodeModules; move or delete it"
          )
        os.symlink(link, nodeModules)
      }
    }

    Seq("node", (nodeModules / "vite" / "bin" / "vite.js").toString) ++
      viteConfig().toSeq.flatMap(c => Seq("--config", c.path.toString))
  }

  /** Prepares everything Vite needs, and returns the command that starts its
    * dev server when run in [[viteRoot]] with [[viteEnvironment]].
    */
  def viteCommand() = Task.Command(prepareVite())

  def viteBuild = Task {
    viteSources()
    os.call(
      prepareVite() ++
        Seq("build", "--outDir", Task.dest.toString) ++
        viteBuildArgs(),
      cwd = viteRoot(),
      env = viteEnvironment()
    )
    PathRef(Task.dest)
  }
}
