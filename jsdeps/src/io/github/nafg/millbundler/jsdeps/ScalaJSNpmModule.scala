package io.github.nafg.millbundler.jsdeps

import mill.*
import mill.scalajslib.TestScalaJSModule
import mill.scalajslib.api.JsEnvConfig
import mill.api.BuildCtx

//noinspection ScalaUnusedSymbol,ScalaWeakerAccess
trait ScalaJSNpmModule extends ScalaJSDepsModule {
  def npmCommand = Task {
    if (System.getProperty("os.name").toLowerCase.contains("windows"))
      "npm.cmd"
    else
      "npm"
  }

  def npmInstallCommand =
    Task { Seq(npmCommand(), "install", "--force") }

  protected def packageJson(deps: JsDeps) =
    ujson.Obj(
      "dependencies" -> deps.dependencies,
      "devDependencies" -> deps.devDependencies
    )

  def npmInstall = Task {
    val pkgJson = packageJson(allJsDeps())

    os.write.over(Task.dest / "package.json", pkgJson.render(2) + "\n")

    try
      os.call(npmInstallCommand(), cwd = Task.dest)
    catch {
      case e: Exception =>
        throw new RuntimeException("Error running npm install", e)
    }

    PathRef(Task.dest)
  }

  /** Make the npm install available in the current task's dest so that tools
    * can resolve node modules from the files there.
    */
  protected def linkNodeModules = Task.Anon {
    os.copy.over(
      npmInstall().path / "package.json",
      Task.dest / "package.json"
    )

    for (name <- Seq("node_modules", "package-lock.json")) {
      val target = npmInstall().path / name
      val link = Task.dest / name
      if (!os.isLink(link))
        try os.symlink(link, target)
        catch {
          // e.g. Windows without symlink privileges, or a leftover real
          // file/dir from a previous fallback; fall back to copying
          case _: java.io.IOException | _: UnsupportedOperationException =>
            os.copy.over(target, link)
        }
    }
  }

  def printJsUpdates() =
    Task.Command {
      import scala.io.AnsiColor.{BOLD, RESET}
      val logger = Task.log
      def pad(s: String, len: Int): String = s.padTo(len, 32.toChar)

      val deps =
        (jsDeps().dependencies ++ jsDeps().devDependencies).toSeq.sortBy(_._1)
      val maxPkgLen = deps.map(_._1.length).max
      val maxVerLen = deps.map(_._2.length).max
      val proj = this.toString()
      val latestVersions =
        for ((pkg, ver) <- deps)
          yield (
            pkg,
            ver,
            os.call(Seq("npm", "view", pkg, "dist-tags.latest")).out.trim()
          )
      val updates = latestVersions.filter(x => x._2 != x._3)
      if (updates.nonEmpty) {
        logger.info(
          s"$BOLD$proj $RESET${updates.length} new npm package versions"
        )
        for ((pkg, cur, latest) <- updates)
          logger.info(
            s"  $BOLD${pad(pkg, maxPkgLen)}$RESET ${pad(cur, maxVerLen)} -> $latest"
          )
      }
    }
}
//noinspection ScalaWeakerAccess
object ScalaJSNpmModule {
  trait Test extends TestScalaJSModule with ScalaJSNpmModule {
    override def jsEnvConfig = Task {
      val path = npmInstall().path / "node_modules"
      JsEnvConfig.NodeJs(env = Map("NODE_PATH" -> path.toString))
    }
  }
}
