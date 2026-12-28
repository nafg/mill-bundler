package io.github.nafg.millbundler

import io.github.nafg.millbundler.testcommon.BaseSuite
import mill.api.Discover
import mill.util.TokenReaders.*

class JsdomSuite extends BaseSuite {
  test("Rollup") {
    object build extends BaseBuild {
      object test
          extends BaseTestModule
          with ScalaJSRollupModule.Test
          with ScalaJSBundleModule.JsdomTest {
        lazy val millDiscover = Discover[this.type]
      }

      lazy val millDiscover = Discover[this.type]
    }

    checkTestResults(build.test, "jsdom")
  }

  test("Webpack") {
    object build extends BaseBuild {
      object test
          extends BaseTestModule
          with ScalaJSWebpackModule.Test
          with ScalaJSBundleModule.JsdomTest {
        lazy val millDiscover = Discover[this.type]
      }

      lazy val millDiscover = Discover[this.type]
    }

    checkTestResults(build.test, "jsdom")
  }
}
