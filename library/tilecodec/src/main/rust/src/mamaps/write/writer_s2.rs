impl StreamWriter {
    /// The build id the header carries: the generator's id, or, with
    /// [`Options::build_id_from_content`], [`content_build_id`] of it and the tile digest.
    pub fn header_build_id(&self) -> u64 {
        if self.options.build_id_from_content {
            content_build_id(self.options.build_id, self.content)
        } else {
            self.options.build_id
        }
    }
}
