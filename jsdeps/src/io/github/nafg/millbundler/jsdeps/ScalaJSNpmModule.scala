package io.github.nafg.millbundler.jsdeps

import mill.*
import mill.scalajslib.TestScalaJSModule
import mill.scalajslib.api.JsEnvConfig
import mill.api.BuildCtx

//noinspection ScalaUnusedSymbol,ScalaWeakerAccess
trait ScalaJSNpmModule extends ScalaJSDepsModule {
  import ScalaJSNpmModule.LockfileMode

  def npmCommand = Task {
    if (System.getProperty("os.name").toLowerCase.contains("windows"))
      "npm.cmd"
    else
      "npm"
  }

  /** Whether the build is running on CI. By default, whether the environment
    * variable `CI` is `true`.
    */
  def isCI: Task.Simple[Boolean] =
    Task.Input(Task.env.get("CI").contains("true"))

  /** What [[npmInstall]] does with [[npmLockfile]]. */
  def npmLockfileMode: Task.Simple[LockfileMode] = Task {
    if (isCI()) LockfileMode.Check else LockfileMode.Update
  }

  /** Where to keep the `package-lock.json` that records the exact versions
    * [[npmInstall]] installs.
    *
    * Modules can share a [[moduleDir]], so the default file name includes the
    * parts of the module's path that aren't in the directory's path, as in
    * `package-lock-2.13.16.json` for a cross module.
    */
  def npmLockfile: os.Path = {
    val inDirectoryPath = moduleDir.relativeTo(BuildCtx.workspaceRoot).segments
    val suffix = moduleSegments.parts
      .diff(inDirectoryPath)
      .map(part => "-" + part.replaceAll("[/:]", "_"))
      .mkString
    moduleDir / s"package-lock$suffix.json"
  }

  /** The command that installs the npm packages: `npm ci` in `Check` mode,
    * which fails if the lockfile doesn't match [[allJsDeps]], and `npm install`
    * otherwise. With `--package-lock-only` added, it also updates
    * [[npmLockfile]]. To pass more options to npm, add them to
    * `super.npmInstallCommand()` rather than replace it.
    */
  def npmInstallCommand =
    Task {
      val subcommand =
        if (npmLockfileMode() == LockfileMode.Check) "ci" else "install"
      Seq(npmCommand(), subcommand, "--force")
    }

  protected def packageJson(deps: JsDeps) =
    ujson.Obj(
      "dependencies" -> deps.dependencies,
      "devDependencies" -> deps.devDependencies
    )

  private def writePackageJson(dir: os.Path, deps: JsDeps) =
    os.write.over(dir / "package.json", packageJson(deps).render(2) + "\n")

  private def committedNpmLockfile = Task.Source(npmLockfile)

  private def howToUpdateLockfile =
    "build where npmLockfileMode is Update (by default, anywhere but on CI) and commit the file"

  // Separate from npmInstall, so that updating the committed lockfile, which is
  // an input, doesn't cause another install
  private def npmLockfileToInstall: Task.Simple[Option[PathRef]] = Task {
    val committed = committedNpmLockfile().path
    val mode = npmLockfileMode()
    Option.when(mode != LockfileMode.Off) {
      val otherPackageJson = committed / os.up / "package.json"
      if (committed.last == "package-lock.json" && os.exists(otherPackageJson))
        Task.fail(
          s"$committed belongs to $otherPackageJson. Set npmLockfile to another path, or npmLockfileMode to Off."
        )
      if (mode == LockfileMode.Update) {
        val updated = Task.dest / "package-lock.json"
        writePackageJson(Task.dest, allJsDeps())
        if (os.exists(committed)) os.copy(committed, updated)
        os.call(npmInstallCommand() :+ "--package-lock-only", cwd = Task.dest)
        BuildCtx.withFilesystemCheckerDisabled {
          os.copy.over(updated, committed, createFolders = true)
        }
      } else if (!os.exists(committed))
        Task.fail(s"$committed is missing. To create it, $howToUpdateLockfile.")
      // Revalidated, so that undoing the update makes this task run again
      PathRef(committed).withRevalidateOnce
    }
  }

  def npmInstall = Task {
    writePackageJson(Task.dest, allJsDeps())
    for (lockfile <- npmLockfileToInstall())
      os.copy.over(lockfile.path, Task.dest / "package-lock.json")

    try
      os.call(npmInstallCommand(), cwd = Task.dest)
    catch {
      case e: Exception =>
        val advice = npmLockfileToInstall().fold("")(lockfile =>
          s". If ${lockfile.path} doesn't match the module's npm dependencies, $howToUpdateLockfile."
        )
        throw new RuntimeException("Error running npm install" + advice, e)
    }

    PathRef(Task.dest)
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
  enum LockfileMode derives upickle.default.ReadWriter {

    /** Create the lockfile if it is missing, and update it if it doesn't match
      * the module's npm dependencies.
      */
    case Update

    /** Fail if the lockfile is missing or doesn't match the module's npm
      * dependencies.
      */
    case Check

    /** Don't use a lockfile. npm chooses the versions at each install. */
    case Off
  }

  trait Test extends TestScalaJSModule with ScalaJSNpmModule {
    override def jsEnvConfig = Task {
      val path = npmInstall().path / "node_modules"
      JsEnvConfig.NodeJs(env = Map("NODE_PATH" -> path.toString))
    }
  }
}
