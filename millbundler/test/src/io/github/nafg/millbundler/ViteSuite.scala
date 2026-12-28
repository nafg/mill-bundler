package io.github.nafg.millbundler

import io.github.nafg.millbundler.jsdeps.JsDeps
import io.github.nafg.millbundler.testcommon.BaseSuite
import mill.*
import mill.api.Discover
import mill.scalajslib.api.ModuleKind
import mill.testkit.{TestRootModule, UnitTester}

class ViteSuite extends BaseSuite {
  trait ViteModule extends BaseModule with ScalaJSViteModule {
    override def viteVersion = "8.0.13"
    override def viteSources = Task.Sources("index.html", "main.js")
    override def jsDeps = Task(super.jsDeps() ++ JsDeps("ms" -> "2.1.3"))
  }

  private val textFromMs = "val is not a non-empty string or a valid number"

  private def builtJavaScript(tester: UnitTester, module: ScalaJSViteModule) =
    tester(module.viteBuild) match {
      case Left(failure) => failure.throwException
      case Right(result) =>
        os.list(result.value.path / "assets").map(os.read(_)).mkString
    }

  test("viteBuild bundles an npm package, and builds again after an edit") {
    object build extends TestRootModule with ViteModule {
      lazy val millDiscover = Discover[this.type]
    }

    UnitTester(build, resourceFolder / "vite").scoped { tester =>
      assert(builtJavaScript(tester, build).contains(textFromMs))
      os.write.over(
        build.moduleDir / "main.js",
        "document.body.textContent = 'changed';"
      )
      assert(builtJavaScript(tester, build).contains("changed"))
    }
  }

  test("viteBuild fails rather than replace an existing node_modules") {
    object build extends TestRootModule with ViteModule {
      override def npmInstall = Task(PathRef(Task.dest))
      lazy val millDiscover = Discover[this.type]
    }

    UnitTester(build, resourceFolder / "vite").scoped { tester =>
      val existing = build.moduleDir / "node_modules" / "existing.js"
      os.write(existing, "", createFolders = true)
      tester(build.viteBuild) match {
        case Left(failure) =>
          assert(failure.toString.contains("has to be a link"), failure)
        case Right(_) => fail("viteBuild succeeded")
      }
      assert(os.exists(existing))
    }
  }

  test("viteBuild bundles npm packages that a nested module's Scala.js uses") {
    object build extends TestRootModule {
      object frontend extends ViteModule {
        override def moduleKind = ModuleKind.ESModule
        override def viteSources =
          Task.Sources("index.html", "main.js", "vite.config.js")
        override def vitePreparedInputs = Task(Seq(viteFastLinkJS()))
        override def viteEnvironment =
          Task(Map("SCALAJS_OUTPUT" -> viteFastLinkJS().path.toString))
      }
      lazy val millDiscover = Discover[this.type]
    }

    UnitTester(build, resourceFolder / "vite-scalajs").scoped { tester =>
      assert(builtJavaScript(tester, build.frontend).contains(textFromMs))
    }
  }
}
