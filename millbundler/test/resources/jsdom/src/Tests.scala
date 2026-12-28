import scala.scalajs.js.Dynamic.global

class Tests extends munit.FunSuite {
  test("document is available") {
    global.document.body.innerHTML = "<p>hello</p>"
    assertEquals(
      global.document.querySelector("p").textContent.toString,
      "hello"
    )
  }
}
