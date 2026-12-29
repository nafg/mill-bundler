package io.github.nafg.millbundler.jsdeps

import io.github.nafg.millbundler.testcommon.BaseSuite
import mill.*
import mill.api.Discover
import mill.scalalib.{SbtModule, TestModule}
import mill.testkit.{TestRootModule, UnitTester}

class NpmLockfileSuite extends BaseSuite {
  class LockedBuild(deps: JsDeps) extends BaseBuild with ScalaJSNpmModule {
    def lockfile = moduleDir / "package-lock.json"

    override def jsDeps = Task(deps)
    lazy val millDiscover = Discover[this.type]

    def lockMs(version: String) =
      os.write.over(
        lockfile,
        ujson.Obj(
          "lockfileVersion" -> 3,
          "packages" -> ujson.Obj(
            "node_modules/ms" -> ujson.Obj("version" -> version)
          )
        )
      )

    def lockedVersion(pkg: String) =
      ujson
        .read(os.read(lockfile))("packages")(s"node_modules/$pkg")("version")
        .str
  }

  private val onCI = Map("CI" -> "true")

  private def assertInstallFails(
      tester: UnitTester,
      build: LockedBuild,
      message: String
  ) = {
    val failure = intercept[Exception](evaluate(tester, build.npmInstall))
    assert(failure.getMessage.contains(message), failure)
  }

  test("npmInstall installs the version in the lockfile, also after an edit") {
    val build = new LockedBuild(JsDeps("ms" -> "^2.0.0"))

    UnitTester(build, null, env = notOnCI).scoped { tester =>
      def installedVersion() = {
        val installed =
          evaluate(tester, build.npmInstall).path / "node_modules" / "ms"
        ujson.read(os.read(installed / "package.json"))("version").str
      }

      build.lockMs("2.0.0")
      assertEquals(installedVersion(), "2.0.0")
      build.lockMs("2.1.1")
      assertEquals(installedVersion(), "2.1.1")
    }
  }

  test("npmInstall adds a new dependency to the lockfile and keeps the rest") {
    val build =
      new LockedBuild(JsDeps("ms" -> "^2.0.0", "is-number" -> "7.0.0"))

    UnitTester(build, null, env = notOnCI).scoped { tester =>
      build.lockMs("2.0.0")
      evaluate(tester, build.npmInstall)
      assertEquals(build.lockedVersion("is-number"), "7.0.0")
      assertEquals(build.lockedVersion("ms"), "2.0.0")
    }
  }

  test("npmInstall doesn't run again after it creates the lockfile") {
    val build = new LockedBuild(JsDeps("ms" -> "^2.0.0"))

    UnitTester(build, null, env = notOnCI).scoped { tester =>
      val marker = evaluate(tester, build.npmInstall).path / "marker"
      os.write(marker, "")
      evaluate(tester, build.npmInstall)
      assert(os.exists(marker))
    }
  }

  test("npmInstall creates the lockfile again after it is deleted") {
    val build = new LockedBuild(JsDeps("ms" -> "^2.0.0"))

    UnitTester(build, null, env = notOnCI).scoped { tester =>
      evaluate(tester, build.npmInstall)
      os.remove(build.lockfile)
      evaluate(tester, build.npmInstall)
      assert(os.exists(build.lockfile))
    }
  }

  test("Modules that share a directory have their own lockfiles") {
    object build extends TestRootModule {
      object app extends Cross[AppModule]("2.13.16", "a/b")
      trait AppModule
          extends BaseModule
          with ScalaJSNpmModule
          with SbtModule
          with Cross.Module[String] {
        override def jsDeps = Task(JsDeps("ms" -> "2.1.3"))
        object test
            extends SbtTests
            with ScalaJSTests
            with ScalaJSNpmModule
            with TestModule.Munit
      }
      lazy val millDiscover = Discover[this.type]
    }

    UnitTester(build, null, env = notOnCI).scoped { tester =>
      evaluate(tester, build.app("2.13.16").npmInstall)
      evaluate(tester, build.app("2.13.16").test.npmInstall)
      evaluate(tester, build.app("a/b").npmInstall)
      assertEquals(
        os.list(build.moduleDir / "app").map(_.last),
        Seq(
          "package-lock-2.13.16-test.json",
          "package-lock-2.13.16.json",
          "package-lock-a_b.json"
        )
      )
    }
  }

  test("npmInstall fails rather than use another npm project's lockfile") {
    val build = new LockedBuild(JsDeps("ms" -> "2.1.3"))

    UnitTester(build, null, env = notOnCI).scoped { tester =>
      os.write(build.moduleDir / "package.json", "{}")
      build.lockMs("2.0.0")
      assertInstallFails(tester, build, "belongs to")
      assertEquals(build.lockedVersion("ms"), "2.0.0")
    }
  }

  test("Options added to npmInstallCommand apply to updating the lockfile") {
    val build = new LockedBuild(JsDeps("ms" -> "2.1.3")) {
      override def npmInstallCommand =
        super.npmInstallCommand() :+ "--lockfile-version=2"
    }

    UnitTester(build, null, env = notOnCI).scoped { tester =>
      evaluate(tester, build.npmInstall)
      val lockfile = ujson.read(os.read(build.lockfile))
      assertEquals(lockfile("lockfileVersion").num, 2.0)
    }
  }

  test("npmInstall doesn't need or create a lockfile when it's turned off") {
    val build = new LockedBuild(JsDeps("ms" -> "2.1.3")) {
      override def npmLockfileMode = ScalaJSNpmModule.LockfileMode.Off
    }

    UnitTester(build, null, env = onCI).scoped { tester =>
      evaluate(tester, build.npmInstall)
      assert(!os.exists(build.lockfile))
    }
  }

  test("On CI, npmInstall fails when the lockfile doesn't match jsDeps") {
    val build = new LockedBuild(JsDeps("ms" -> "2.1.3"))

    UnitTester(build, null, env = onCI).scoped { tester =>
      build.lockMs("2.0.0")
      assertInstallFails(tester, build, "npmLockfileMode")
      assertEquals(build.lockedVersion("ms"), "2.0.0")
    }
  }

  test("On CI, a missing lockfile fails even with a replaced command") {
    val build = new LockedBuild(JsDeps("ms" -> "2.1.3")) {
      // Unlike the default, `npm install` accepts a missing lockfile
      override def npmInstallCommand = Task(Seq(npmCommand(), "install"))
    }

    UnitTester(build, null, env = onCI).scoped { tester =>
      assertInstallFails(tester, build, "is missing")
      assert(!os.exists(build.lockfile))
    }
  }

  test(
    "On CI, npmInstall accepts a lockfile it created elsewhere, even when peer dependencies conflict"
  ) {
    val build =
      new LockedBuild(JsDeps("react" -> "18.2.0", "react-dom" -> "17.0.2"))

    UnitTester(build, null, env = notOnCI)
      .scoped(evaluate(_, build.npmInstall))
    os.remove.all(build.moduleDir / "out")
    UnitTester(build, null, env = onCI, resetSourcePath = false)
      .scoped(evaluate(_, build.npmInstall))
  }
}
